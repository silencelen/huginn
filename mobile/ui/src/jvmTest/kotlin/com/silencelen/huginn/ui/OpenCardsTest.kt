package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private fun said(seq: Int) = TranscriptEvent(seq = seq, kind = "user", text = "said $seq", ts = 1_700_000_000_000L + seq)
private fun agent(seq: Int) = TranscriptEvent(seq = seq, kind = "assistant", text = "agent $seq", ts = 1_700_000_000_000L + seq, sidechain = true)

/**
 * The REAL subagent card ([TranscriptRowItem]) with its open state held above the list
 * ([LocalOpenCards]), as both apps hold it, and the real [EarlierHistory] keeping the reader's
 * place. Before, a card's open state lived under its list key (its first event): when a page
 * landing above merged with it, or the window dropped its first events, it came back CLOSED under
 * the reader. Now it stays open and the line the reader was reading in it stays where it was.
 */
@OptIn(ExperimentalTestApi::class)
class OpenCardsTest {

    private class Conv(events: List<TranscriptEvent>) {
        var events by mutableStateOf(events)
        var start by mutableStateOf(1_000_000L)
        val state = LazyListState()
        val cards = OpenCards()
    }

    private fun ComposeUiTest.open(c: Conv) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                val rows = remember(c.events) { TranscriptGroups.group(c.events) }
                val keys = remember(rows) { TranscriptGroups.keys(rows) }
                EarlierHistory(
                    listState = c.state, key = "s", rows = rows, lead = 0, windowStart = c.start,
                    hasEarlier = false, load = EarlierLoad.IDLE, onLoad = {},
                )
                CompositionLocalProvider(LocalOpenCards provides c.cards) {
                    LazyColumn(Modifier.height(400.dp), state = c.state) {
                        items(rows.size, key = { keys[it] }) { i -> TranscriptRowItem(rows[i], onCopy = {}) }
                        // Both apps end the conversation's list with the queued notes.
                        item(key = "queued-notes") { Box(Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
        repeat(10) { mainClock.advanceTimeByFrame() }
    }

    /** Where the line [text] is on screen (its top), or null when it is not drawn. */
    private fun ComposeUiTest.lineAt(text: String): Float? =
        onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top

    /** Opens the first card (a click on its header), lets it unfold, and scrolls [into] px into the list. */
    private fun ComposeUiTest.openCardAndRead(c: Conv, into: Int) {
        onNodeWithText("Subagent", useUnmergedTree = true).performClick()
        repeat(60) { mainClock.advanceTimeByFrame() }
        runOnIdle { runBlocking { c.state.scrollToItem(0, into) } }
        repeat(5) { mainClock.advanceTimeByFrame() }
    }

    private fun ComposeUiTest.keptEveryFrame(line: String, change: () -> Unit): String? {
        val before = lineAt(line) ?: return "premise: \"$line\" is not on screen"
        change()
        val seen = (1..30).map { mainClock.advanceTimeByFrame(); lineAt(line) }
        return if (seen.all { it != null && abs(it - before) <= 1f }) null
        else "\"$line\" was at $before; per frame ${seen.distinct()} (null: the card closed or the line went off screen)"
    }

    @Test
    fun `a page whose last events merge with the open card the reader is in - it stays open, their line stays`() = runComposeUiTest {
        // The loaded window starts with a run (agents 16-40), then the main thread.
        val c = Conv((16..40).map { agent(it) } + (41..80).map { said(it) })
        open(c)
        openCardAndRead(c, into = 300)
        val miss = keptEveryFrame("agent 30") {
            // The page above ends with five more of the same run: they merge into the card.
            c.events = (1..10).map { said(it - 20) } + (11..15).map { agent(it - 20) } + c.events
            c.start -= 500_000L
        }
        assertTrue(miss == null, miss)
    }

    @Test
    fun `rows go from the top through the open card as a page lands below - it stays open, their line stays`() = runComposeUiTest {
        // A window read far back: rows, a long run (agents 11-60), rows.
        val c = Conv((1..10).map { said(it) } + (11..60).map { agent(it) } + (61..100).map { said(it) })
        open(c)
        runOnIdle { runBlocking { c.state.scrollToItem(10, 0) } }
        repeat(5) { mainClock.advanceTimeByFrame() }
        openCardAndRead(c, into = 0)
        runOnIdle { runBlocking { c.state.scrollToItem(10, 600) } }
        repeat(5) { mainClock.advanceTimeByFrame() }
        val miss = keptEveryFrame("agent 45") {
            // A page below lands and, past the ceiling, the oldest twenty events go: the card loses its first ten.
            c.events = c.events.drop(20) + (101..130).map { said(it) }
            c.start += 400_000L
        }
        assertTrue(miss == null, miss)
    }

    @Test
    fun `a card opened stays open as its run grows at its end`() = runComposeUiTest {
        val c = Conv((1..5).map { said(it) } + (6..20).map { agent(it) })
        open(c)
        onNodeWithText("Subagent", useUnmergedTree = true).performClick()
        repeat(60) { mainClock.advanceTimeByFrame() }
        c.events = c.events + agent(21)
        repeat(30) { mainClock.advanceTimeByFrame() }
        assertTrue(lineAt("agent 21") != null || lineAt("agent 6") != null, "the card closed as its run grew")
    }
}
