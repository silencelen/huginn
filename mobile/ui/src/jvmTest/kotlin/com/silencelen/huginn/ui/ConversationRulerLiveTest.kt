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
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

/**
 * The long-session ruler beside a live conversation (D3c): it keeps following the
 * newest after the person's wheel at the newest end, a tap on the phone's strip
 * lands where it was tapped, the label held after a lift names the message picked,
 * and an earlier page landing above leaves a stretch the person moved.
 */
@OptIn(ExperimentalTestApi::class)
class ConversationRulerLiveTest {

    private fun idx(count: Int) = PersonIndex((0 until count).map { PersonMark(it * 1_000L, text = "ask $it") }, size = count * 1_000L)

    /** Messages [from] until [count], each a user row at its byte and an answer: two 40 dp rows a message. */
    private fun rows(from: Int, count: Int) = TranscriptGroups.group(
        (from until count).flatMap { k ->
            listOf(
                TranscriptEvent(seq = 2 * k + 1, kind = "user", text = "ask $k", at = k * 1_000L),
                TranscriptEvent(seq = 2 * k + 2, kind = "assistant", text = "answer $k"),
            )
        },
    )

    private class Rig(var list: LazyListState? = null, var scope: CoroutineScope? = null)

    /**
     * A live session of [count] messages whose window starts at message [from]; rows keyed by
     * their place in the whole conversation, as the apps key them. [scrollOnJump]: a jump shows
     * its row at the top of the list, as the history reveal does.
     */
    private fun ComposeUiTest.live(
        count: MutableState<Int>,
        from: MutableState<Int> = mutableStateOf(0),
        following: MutableState<Boolean>,
        first: Int,
        touch: Boolean,
        jumped: MutableList<PersonMark> = mutableListOf(),
        scrollOnJump: Boolean = false,
    ): Rig {
        val rig = Rig()
        setContent {
            val c = count.value
            val f = from.value
            val index = remember(c) { idx(c) }
            val rs = remember(f, c) { rows(f, c) }
            val state = remember { LazyListState(first) }
            val scope = rememberCoroutineScope()
            rig.list = state
            rig.scope = scope
            Row(Modifier.size(320.dp, 400.dp)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = state) {
                    items(rs.size, key = { 2 * f + it }) { Text("row ${2 * f + it}", Modifier.height(40.dp)) }
                }
                ConversationRuler(
                    index, rs, 0, start = f * 1_000L, end = c * 1_000L, listState = state, touch = touch,
                    onJump = { mark ->
                        jumped += mark
                        if (scrollOnJump) scope.launch { state.scrollToItem((2 * (mark.at / 1_000L - f)).toInt()) }
                    },
                    following = following.value,
                )
            }
        }
        waitForIdle()
        return rig
    }

    /** The session goes on at the tail: [more] messages, the list following its newest row each time. */
    private fun ComposeUiTest.grow(rig: Rig, count: MutableState<Int>, more: Int) {
        repeat(more) {
            count.value += 1
            waitForIdle()
            rig.scope!!.launch { rig.list!!.scrollToItem(2 * count.value - 10) }
            waitForIdle()
        }
    }

    @Test
    fun `at the live tail the stretch keeps the newest messages as the session grows`() = runComposeUiTest {
        val count = mutableStateOf(200)
        val rig = live(count, following = mutableStateOf(true), first = 390, touch = false)
        onNodeWithText("↑ 173 earlier").assertExists()
        grow(rig, count, 3)
        onNodeWithText("↑ 176 earlier").assertExists()
        onNodeWithText("newer", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a wheel toward newer that moved nothing does not stop the stretch following the live tail`() = runComposeUiTest {
        val count = mutableStateOf(200)
        val rig = live(count, following = mutableStateOf(true), first = 390, touch = false)
        onNodeWithText("↑ 173 earlier").assertExists()
        // The stretch already ends at the newest: this wheel moves nothing.
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, 0.5f)); scroll(3f) }
        waitForIdle()
        onNodeWithText("↑ 173 earlier").assertExists()
        grow(rig, count, 3)
        onNodeWithText("newer", substring = true).assertDoesNotExist()
        onNodeWithText("↑ 176 earlier").assertExists()
    }

    @Test
    fun `a stretch wheeled back and then returned to the newest end follows the live tail again`() = runComposeUiTest {
        val count = mutableStateOf(200)
        val rig = live(count, following = mutableStateOf(true), first = 390, touch = false)
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, 0.5f)); scroll(-3f) }
        waitForIdle()
        onNodeWithText("↑ 165 earlier").assertExists()
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, 0.5f)); scroll(6f) }
        waitForIdle()
        onNodeWithText("↑ 173 earlier").assertExists()
        onNodeWithText("newer", substring = true).assertDoesNotExist()
        grow(rig, count, 3)
        onNodeWithText("newer", substring = true).assertDoesNotExist()
        onNodeWithText("↑ 176 earlier").assertExists()
    }

    @Test
    fun `a newer chip that pages the stretch to the newest end follows the live tail again`() = runComposeUiTest {
        val count = mutableStateOf(200)
        val rig = live(count, following = mutableStateOf(true), first = 390, touch = false)
        // About one message back: the rows on screen stay inside the stretch, so the chip pages.
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, 0.5f)); scroll(-0.36f) }
        waitForIdle()
        onNodeWithText("↑ 172 earlier").assertExists()
        onNodeWithTag(RULER_HERE_TAG, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("↓ 1 newer").performClick()
        waitForIdle()
        onNodeWithText("↑ 173 earlier").assertExists()
        grow(rig, count, 3)
        onNodeWithText("newer", substring = true).assertDoesNotExist()
        onNodeWithText("↑ 176 earlier").assertExists()
    }

    @Test
    fun `a quick tap on the top tick of the phone strip jumps to that tick, not one the end roll brought`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        live(mutableStateOf(200), following = mutableStateOf(false), first = 390, touch = true, jumped = jumped)
        onNodeWithText("↑ 181 earlier").assertExists()
        // Message 181 is the stretch's first tick, 8 dp from the top (pad), inside the 36 dp end zone.
        mainClock.autoAdvance = false
        val strip = onNodeWithTag(RULER_TAG)
        strip.performTouchInput { down(Offset(width / 2f, 8.dp.toPx())) }
        mainClock.advanceTimeBy(32)
        onNodeWithText("ask 181").assertExists()
        // A tap is down for about a tenth of a second.
        mainClock.advanceTimeBy(68)
        strip.performTouchInput { up() }
        mainClock.advanceTimeBy(50)
        assertEquals(listOf(181_000L), jumped.map { it.at }, "a tap jumps to the tick it touched")
    }

    @Test
    fun `a finger resting where it landed in an end zone rolls the stretch on after a moment, not at once`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        live(mutableStateOf(200), following = mutableStateOf(false), first = 0, touch = true, jumped = jumped)
        onNodeWithText("↓ 181 newer").assertExists()
        mainClock.autoAdvance = false
        val strip = onNodeWithTag(RULER_TAG)
        // Landed in the bottom end zone, 4 dp from the edge, and held there.
        strip.performTouchInput { down(Offset(width / 2f, height - 4.dp.toPx())) }
        mainClock.advanceTimeBy(250)
        onNodeWithText("↓ 181 newer").assertExists()
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("↓ 181 newer").assertDoesNotExist()
        onNodeWithText("earlier", substring = true).assertExists()
        assertEquals(emptyList(), jumped, "no jump while the finger is down")
        strip.performTouchInput { up() }
        mainClock.advanceTimeBy(50)
        assertEquals(1, jumped.size, "the lift jumps")
    }

    @Test
    fun `the label held after a lift names the message jumped to while the stretch follows the jump`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        live(mutableStateOf(200), following = mutableStateOf(false), first = 390, touch = true, jumped = jumped, scrollOnJump = true)
        onNodeWithText("↑ 181 earlier").assertExists()
        mainClock.autoAdvance = false
        val strip = onNodeWithTag(RULER_TAG)
        // 40 dp: outside the end zone (36 dp), nearest message 183 (48.4 dp) over 182 (28.2 dp).
        strip.performTouchInput { down(Offset(width / 2f, 40.dp.toPx())) }
        mainClock.advanceTimeBy(48)
        onNodeWithText("ask 183").assertExists()
        strip.performTouchInput { up() }
        mainClock.advanceTimeBy(200)
        assertEquals(listOf(183_000L), jumped.map { it.at })
        // Still within the 0.9 s hold: the label is up, and it is the message the list went to.
        onNodeWithTag(RULER_TIP_TAG).assertExists()
        onNodeWithText("ask 183").assertExists()
    }

    @Test
    fun `an earlier page landing above the reader leaves a stretch the person wheeled where they put it`() = runComposeUiTest {
        val from = mutableStateOf(100)
        live(mutableStateOf(200), from = from, following = mutableStateOf(false), first = 0, touch = false)
        // The rows on screen are messages 100 to 105: the stretch starts three before them.
        onNodeWithText("↑ 97 earlier").assertExists()
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, 0.5f)); scroll(6f) }
        waitForIdle()
        onNodeWithText("↑ 114 earlier").assertExists()
        // The reader is at the top of the window: the next earlier page lands above, the rows
        // on screen stay where they are (keyed), only their index in the list moves.
        from.value = 80
        waitForIdle()
        onNodeWithText("row 200").assertExists()
        onNodeWithText("↑ 114 earlier").assertExists()
    }

    @Test
    fun `only the main mouse button jumps from the ruler`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        live(mutableStateOf(200), following = mutableStateOf(false), first = 390, touch = false, jumped = jumped)
        onNodeWithText("↑ 173 earlier").assertExists()
        // The stretch is messages 173 to 199, a tick each 384 / 27 dp from 8 dp: 186 at 192.9 dp.
        val strip = onNodeWithTag(RULER_TAG)
        strip.performMouseInput { moveTo(Offset(width / 2f, 193.dp.toPx())); press(MouseButton.Secondary); release(MouseButton.Secondary) }
        waitForIdle()
        strip.performMouseInput { moveTo(Offset(width / 2f, 193.dp.toPx())); press(MouseButton.Tertiary); release(MouseButton.Tertiary) }
        waitForIdle()
        assertEquals(emptyList(), jumped, "a right or middle click is no jump")
        strip.performMouseInput { click(Offset(width / 2f, 193.dp.toPx())) }
        waitForIdle()
        assertEquals(listOf(186_000L), jumped.map { it.at })
    }
}
