package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** The ruler settles at the newest end and starts fresh in each session (D3c fix round). */
@OptIn(ExperimentalTestApi::class)
class ConversationRulerSettleTest {

    private fun idx(count: Int) = PersonIndex((0 until count).map { PersonMark(it * 1_000L, text = "ask $it") }, size = count * 1_000L)

    private fun rows(count: Int) = TranscriptGroups.group(
        (0 until count).flatMap { k ->
            listOf(
                TranscriptEvent(seq = 2 * k + 1, kind = "user", text = "ask $k", at = k * 1_000L),
                TranscriptEvent(seq = 2 * k + 2, kind = "assistant", text = "answer $k"),
            )
        },
    )

    private class Rig(var list: LazyListState? = null, var scope: CoroutineScope? = null)

    /**
     * One conversation pane, ONE list state for every session shown in it (as the desktop's
     * ConversationTab: `rememberLazyListState()` is not keyed on the session). [session] is the
     * session's message count, standing for the session; its rows are keyed per session.
     */
    private fun ComposeUiTest.pane(session: MutableState<Int>, following: MutableState<Boolean>, first: Int, touch: Boolean = false): Rig {
        val rig = Rig()
        setContent {
            val c = session.value
            val index = remember(c) { idx(c) }
            val rs = remember(c) { rows(c) }
            val state = remember { LazyListState(first) }
            rig.list = state
            rig.scope = rememberCoroutineScope()
            Row(Modifier.size(320.dp, 400.dp)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = state) {
                    items(rs.size, key = { "$c:$it" }) { Text("row $it", Modifier.height(40.dp)) }
                }
                ConversationRuler(
                    index, rs, 0, start = 0L, end = c * 1_000L, listState = state, touch = touch,
                    onJump = {}, following = following.value,
                )
            }
        }
        waitForIdle()
        return rig
    }

    private fun ComposeUiTest.grow(rig: Rig, session: MutableState<Int>, more: Int) {
        repeat(more) {
            session.value += 1
            waitForIdle()
            rig.scope!!.launch { rig.list!!.scrollToItem(2 * session.value - 10) }
            waitForIdle()
        }
    }

    private fun ComposeUiTest.chip(word: String): String? = runCatching {
        onNodeWithText(word, substring = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
    }.getOrNull()

    @Test
    fun `a stretch brought back to the newest end by a trackpad, no newer chip left, follows the live tail`() = runComposeUiTest {
        val session = mutableStateOf(200)
        val rig = pane(session, mutableStateOf(true), first = 390)
        onNodeWithText("↑ 173 earlier").assertExists()
        val strip = onNodeWithTag(RULER_TAG)
        // A trackpad's fractional deltas: back about three messages, forward a hair less.
        strip.performMouseInput { moveTo(percentOffset(0.5f, 0.5f)); scroll(-1f) }
        waitForIdle()
        strip.performMouseInput { moveTo(percentOffset(0.5f, 0.5f)); scroll(0.9f) }
        waitForIdle()
        // The ruler says it is at the newest end: no newer chip, the same count earlier as at the end.
        assertEquals(null, chip("newer"), "control: the ruler shows its newest end")
        onNodeWithText("↑ 173 earlier").assertExists()
        grow(rig, session, 3)
        assertEquals(null, chip("newer"), "the stretch froze at the live tail")
        onNodeWithText("↑ 176 earlier").assertExists()
    }

    @Test
    fun `a stretch wheeled back in one session does not freeze the next session's ruler at the live tail`() = runComposeUiTest {
        val session = mutableStateOf(200)
        val rig = pane(session, mutableStateOf(true), first = 390)
        onNodeWithText("↑ 173 earlier").assertExists()
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, 0.5f)); scroll(-3f) }
        waitForIdle()
        onNodeWithText("↑ 165 earlier").assertExists()
        // The pane switches to another session, 300 messages, which follows its newest (a fresh latch).
        session.value = 300
        waitForIdle()
        rig.scope!!.launch { rig.list!!.scrollToItem(2 * 300 - 10) }
        waitForIdle()
        assertEquals(null, chip("newer"), "the new session's stretch is the old one's place")
        onNodeWithText("↑ 273 earlier").assertExists()
    }

    @Test
    fun `control - a finger dragged into the bottom zone rolls at once and stops when it leaves`() = runComposeUiTest {
        val session = mutableStateOf(200)
        pane(session, mutableStateOf(false), first = 0, touch = true)
        assertEquals("↓ 181 newer", chip("newer"))
        mainClock.autoAdvance = false
        val strip = onNodeWithTag(RULER_TAG)
        strip.performTouchInput { down(Offset(width / 2f, height / 2f)) }
        mainClock.advanceTimeBy(48)
        strip.performTouchInput { moveTo(Offset(width / 2f, height - 4.dp.toPx())) }
        // The harness shows a frame's result a few frames late, so look frame by frame for the first change.
        var waited = 0
        var rolled = chip("newer")
        while (rolled == "↓ 181 newer" && waited < 1500) {
            mainClock.advanceTimeBy(16)
            waited += 16
            rolled = chip("newer")
        }
        assertNotEquals("↓ 181 newer", rolled, "dragged into the zone: rolls at once, no rest (nothing rolled in $waited ms)")
        assertEquals(true, waited < 300, "dragged into the zone: rolls at once, no rest (first change after $waited ms)")
        mainClock.advanceTimeBy(300)
        strip.performTouchInput { moveTo(Offset(width / 2f, height / 2f)) }
        mainClock.advanceTimeBy(48)
        val left = chip("newer")
        mainClock.advanceTimeBy(600)
        assertEquals(left, chip("newer"), "a finger that left the zone stops the roll")
        strip.performTouchInput { up() }
        mainClock.advanceTimeBy(50)
    }
}
