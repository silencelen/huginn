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
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val T0 = 1_700_000_000_000L

/** A main-thread message; [t] moves its time (a window read afresh holds other events). */
private fun msg(seq: Int, t: Long = 0L) = TranscriptEvent(seq = seq, kind = "user", text = "said $seq", ts = T0 + t + seq)

/** One event of a subagent's run. */
private fun sub(seq: Int, t: Long = 0L) =
    TranscriptEvent(seq = seq, kind = "assistant", text = "agent $seq", ts = T0 + t + seq, sidechain = true)

/**
 * Hostile checks on the open cards held above the list ([OpenCards], [LocalOpenCards]): the REAL
 * card ([TranscriptRowItem]) in [HuginnTheme], the set remembered as both apps remember it
 * (`rememberSaveable(followKey, saver = OpenCards.Saver)`), the real [EarlierHistory] keeping the
 * place, and the queued-notes item at the list's end. A card's state is read twice: as drawn (its
 * first line, with the card scrolled to the top) and as the set says.
 */
@OptIn(ExperimentalTestApi::class)
class OpenCardsHostileTest {

    private class Conv(events: List<TranscriptEvent>) {
        var events by mutableStateOf(events)
        var start by mutableStateOf(1_000_000L)
        /** The apps' follow key: the conversation, or one agent's tab of it. */
        var followKey by mutableStateOf("s")
        /** True: no set is provided and the card keeps its own state, as before the change. */
        var own by mutableStateOf(false)
        /** A set provided instead of the remembered one (a restored one). */
        var given by mutableStateOf<OpenCards?>(null)
        val state = LazyListState()
        /** The set the list was last composed with. */
        var live: OpenCards? = null
    }

    private fun ComposeUiTest.open(c: Conv) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                val rows = remember(c.events) { TranscriptGroups.group(c.events) }
                val keys = remember(rows) { TranscriptGroups.keys(rows) }
                EarlierHistory(
                    listState = c.state, key = c.followKey, rows = rows, lead = 0, windowStart = c.start,
                    hasEarlier = false, load = EarlierLoad.IDLE, onLoad = {},
                )
                // The apps' own line (desktop SessionView, phone SessionScreen).
                // The apps' line: per SESSION (the follow key's session part), not per stream.
                val held = rememberSaveable(c.followKey.substringBefore('/'), saver = OpenCards.Saver) { OpenCards() }
                val cards = c.given ?: held
                c.live = cards
                CompositionLocalProvider(LocalOpenCards provides (if (c.own) null else cards)) {
                    LazyColumn(Modifier.height(400.dp), state = c.state) {
                        items(rows.size, key = { keys[it] }) { i -> TranscriptRowItem(rows[i], onCopy = {}) }
                        // Both apps end the conversation's list with the queued notes.
                        item(key = "queued-notes") { Box(Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
        frames(10)
    }

    private fun ComposeUiTest.frames(n: Int) = repeat(n) { mainClock.advanceTimeByFrame() }

    /** Where the line [text] is on screen (its top), or null when it is not drawn. */
    private fun ComposeUiTest.lineAt(text: String): Float? =
        onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top

    private fun ComposeUiTest.scrollTo(c: Conv, index: Int, offset: Int = 0) {
        runOnIdle { runBlocking { c.state.scrollToItem(index, offset) } }
        frames(5)
    }

    private fun rows(c: Conv) = TranscriptGroups.group(c.events)

    /** The card holding the event [seq]. */
    private fun card(c: Conv, seq: Int) =
        rows(c).filterIsInstance<TranscriptGroups.Row.Subagents>().first { r -> r.events.any { it.seq == seq } }

    private fun cardIndex(c: Conv, seq: Int) =
        rows(c).indexOfFirst { r -> r is TranscriptGroups.Row.Subagents && r.events.any { it.seq == seq } }

    /** The card holding [seq], scrolled to the top: (drawn open, the set says open). */
    private fun ComposeUiTest.stateOf(c: Conv, seq: Int): Pair<Boolean, Boolean> {
        scrollTo(c, cardIndex(c, seq))
        val card = card(c, seq)
        return (lineAt("agent ${card.events.first().seq}") != null) to (c.live?.isOpen(card) ?: false)
    }

    /** A click on the header of the card holding [seq] (scrolled to the top), and time to unfold or fold. */
    private fun ComposeUiTest.toggle(c: Conv, seq: Int) {
        scrollTo(c, cardIndex(c, seq))
        onAllNodesWithText("Subagent", useUnmergedTree = true)[0].performClick()
        frames(60)
    }

    private fun savedSize(cards: OpenCards): Int? =
        (with(OpenCards.Saver) { SaverScope { true }.save(cards) } as? List<*>)?.size

    private fun ComposeUiTest.keptEveryFrame(line: String, change: () -> Unit): String? {
        val before = lineAt(line) ?: return "premise: \"$line\" is not on screen"
        change()
        val seen = (1..30).map { mainClock.advanceTimeByFrame(); lineAt(line) }
        return if (seen.all { it != null && abs(it - before) <= 1f }) null
        else "\"$line\" was at $before; per frame ${seen.distinct()} (null: the card closed or the line went off screen)"
    }

    private val open = true to true
    private val closed = false to false

    // ---- 1. Open state ----

    @Test
    fun `a card opened then closed stays closed as a page above merges with it`() = runComposeUiTest {
        val c = Conv((16..40).map { sub(it) } + (41..80).map { msg(it) })
        open(c)
        toggle(c, 20)
        val opened = stateOf(c, 20)
        toggle(c, 20)
        val shut = stateOf(c, 20)
        c.events = (1..10).map { msg(it - 20) } + (11..15).map { sub(it - 20) } + c.events
        c.start -= 500_000L
        frames(30)
        val after = stateOf(c, 20)
        assertTrue(opened == open && shut == closed, "premise: opened $opened, closed $shut")
        assertTrue(after == closed, "the closed card came back open after the merge: (drawn, set) = $after")
    }

    @Test
    fun `a card closed after its first events went stays closed when they come back from above`() = runComposeUiTest {
        // A window read far back: rows, a long run (agents 11-60), rows. The reader opens the card.
        val c = Conv((1..10).map { msg(it) } + (11..60).map { sub(it) } + (61..100).map { msg(it) })
        open(c)
        toggle(c, 30)
        // A page below lands and, past the ceiling, the oldest twenty events go: the card loses agents 11-20.
        c.events = c.events.drop(20) + (101..130).map { msg(it) }
        c.start += 400_000L
        frames(30)
        val trimmed = stateOf(c, 30)
        // The reader closes the card...
        toggle(c, 30)
        val shut = stateOf(c, 30)
        val heldAfterClose = savedSize(c.live!!)
        // ...and scrolls back up: the page above lands again and its last events (agents 11-20) merge with the card.
        c.events = (1..10).map { msg(it) } + (11..20).map { sub(it) } + c.events
        c.start -= 400_000L
        frames(30)
        val after = stateOf(c, 30)
        assertTrue(trimmed == open && shut == closed, "premise: after the trim $trimmed, closed $shut")
        assertTrue(
            after == closed,
            "the card the reader closed came back OPEN when its first events came back: (drawn, set) = $after; " +
                "after the close the set still held $heldAfterClose seqs",
        )
    }

    @Test
    fun `two cards next to each other - opening one never opens the other`() = runComposeUiTest {
        val c = Conv((1..5).map { msg(it) } + (6..20).map { sub(it) } + msg(21) + (22..35).map { sub(it) } + (36..60).map { msg(it) })
        open(c)
        toggle(c, 6)
        val first = stateOf(c, 6)
        val second = stateOf(c, 22)
        toggle(c, 22)
        toggle(c, 6)
        val first2 = stateOf(c, 6)
        val second2 = stateOf(c, 22)
        assertTrue(first == open && second == closed, "the first opened: first $first, second $second")
        assertTrue(first2 == closed && second2 == open, "the second opened, the first closed: first $first2, second $second2")
    }

    @Test
    fun `a card split by a main message arriving between its events - both halves stay open`() = runComposeUiTest {
        val c = Conv((1..5).map { msg(it) } + (6..30).map { sub(it) } + (31..60).map { msg(it) })
        open(c)
        toggle(c, 10)
        // A main message lands between agents 17 and 18 (its time between theirs).
        val between = TranscriptEvent(seq = 61, kind = "user", text = "said 61", ts = T0 + 17)
        c.events = (1..5).map { msg(it) } + (6..17).map { sub(it) } + between + (18..30).map { sub(it) } + (31..60).map { msg(it) }
        frames(30)
        val halves = rows(c).count { it is TranscriptGroups.Row.Subagents }
        val a = stateOf(c, 6)
        val b = stateOf(c, 18)
        assertTrue(halves == 2, "premise: the card split in $halves")
        assertTrue(a == open && b == open, "after the split: first half $a, second half $b")
    }

    /** The conversation, an agent's tab (its events copied with sidechain false: no runs), and back. */
    private fun ComposeUiTest.agentTabAndBack(own: Boolean): String? {
        val main = (1..15).map { msg(it) } + (16..40).map { sub(it) } + (41..80).map { msg(it) }
        val c = Conv(main)
        c.own = own
        open(c)
        toggle(c, 20)
        if (!stateOf(c, 20).first) return "premise: the card did not open"
        c.followKey = "s/agent-1"
        c.events = (16..40).map { sub(it).copy(sidechain = false) }
        frames(30)
        val cardsThere = onAllNodesWithText("Subagent", useUnmergedTree = true).fetchSemanticsNodes().size
        val linesThere = lineAt("agent 16") != null
        c.followKey = "s"
        c.events = main
        frames(30)
        val back = stateOf(c, 20)
        return when {
            cardsThere != 0 || !linesThere -> "the agent tab drew $cardsThere card(s), its first line drawn: $linesThere"
            !back.first -> "back from the agent tab, the card the reader had open is CLOSED: (drawn, set) = $back"
            else -> null
        }
    }

    @Test
    fun `an agent tab and back - the card the reader opened is still open`() = runComposeUiTest {
        val miss = agentTabAndBack(own = false)
        assertTrue(miss == null, miss)
    }

    @Test
    fun `an agent tab and back with the card keeping its own state as before the change - still open`() = runComposeUiTest {
        val miss = agentTabAndBack(own = true)
        assertTrue(miss == null, miss)
    }

    @Test
    fun `a window read afresh - numbered anew, its cards start closed`() = runComposeUiTest {
        val c = Conv((1..15).map { msg(it) } + (16..40).map { sub(it) } + (41..80).map { msg(it) })
        open(c)
        toggle(c, 20)
        val opened = stateOf(c, 20)
        // The same conversation read afresh: other events, numbered anew, a run at 26-50.
        val t = 90_000_000L
        c.events = (1..25).map { msg(it, t) } + (26..50).map { sub(it, t) } + (51..90).map { msg(it, t) }
        c.start = 9_000_000L
        frames(30)
        val fresh = stateOf(c, 30)
        assertTrue(opened == open, "premise: opened $opened")
        assertTrue(fresh == closed, "a card of the window read afresh came up OPEN, never opened there: (drawn, set) = $fresh")
    }

    @Test
    fun `the open cards saved and restored - the same card open, the other closed`() = runComposeUiTest {
        val c = Conv((1..5).map { msg(it) } + (6..20).map { sub(it) } + msg(21) + (22..35).map { sub(it) } + (36..60).map { msg(it) })
        open(c)
        toggle(c, 22)
        val saved = with(OpenCards.Saver) { SaverScope { true }.save(c.live!!) }
        val back = saved?.let { OpenCards.Saver.restore(it) }
        assertTrue(back != null, "premise: saved $saved, restored null")
        c.given = back
        frames(10)
        val first = stateOf(c, 6)
        val second = stateOf(c, 22)
        assertTrue(c.live === back, "premise: the restored set is the one provided")
        assertTrue(first == closed && second == open, "restored: first $first, second $second")
    }

    // ---- 2. The place, with the real card ----

    @Test
    fun `a page merges with the open card while the reader is at its very top - their line stays`() = runComposeUiTest {
        val c = Conv((16..40).map { sub(it) } + (41..80).map { msg(it) })
        open(c)
        toggle(c, 20)
        scrollTo(c, 0, 0)
        val miss = keptEveryFrame("agent 16") {
            c.events = (1..10).map { msg(it - 20) } + (11..15).map { sub(it - 20) } + c.events
            c.start -= 500_000L
        }
        assertTrue(miss == null, miss)
    }

    @Test
    fun `a page merges with the open card while the reader is at its very end - their line stays`() = runComposeUiTest {
        val c = Conv((16..40).map { sub(it) } + (41..80).map { msg(it) })
        open(c)
        toggle(c, 20)
        val size = runOnIdle { c.state.layoutInfo.visibleItemsInfo.first { it.index == 0 }.size }
        scrollTo(c, 0, size - 120)
        val miss = keptEveryFrame("agent 40") {
            c.events = (1..10).map { msg(it - 20) } + (11..15).map { sub(it - 20) } + c.events
            c.start -= 500_000L
        }
        assertTrue(miss == null, miss)
    }

    @Test
    fun `a page longer than the screen merges with the open card whose header is off screen - their line stays`() = runComposeUiTest {
        val c = Conv((16..40).map { sub(it) } + (41..80).map { msg(it) })
        open(c)
        toggle(c, 20)
        scrollTo(c, 0, 300)
        val miss = keptEveryFrame("agent 30") {
            c.events = (1..10).map { msg(it - 70) } + (11..60).map { sub(it - 70) } + c.events
            c.start -= 900_000L
        }
        assertTrue(miss == null, miss)
    }

    @Test
    fun `a closed card merges with a page above while the reader reads the rows under it - nothing moves, it stays closed`() = runComposeUiTest {
        val c = Conv((16..40).map { sub(it) } + (41..80).map { msg(it) })
        open(c)
        scrollTo(c, 0, 10)
        val miss = keptEveryFrame("said 43") {
            c.events = (1..10).map { msg(it - 20) } + (11..15).map { sub(it - 20) } + c.events
            c.start -= 500_000L
        }
        val after = stateOf(c, 20)
        assertTrue(miss == null, miss)
        assertTrue(after == closed, "the closed card opened in the merge: (drawn, set) = $after")
    }
}
