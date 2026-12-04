package com.silencelen.huginn.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The ruler band drag reaches both ends of the conversation and stays under the mouse. */
@OptIn(ExperimentalTestApi::class)
class ConversationRulerBandEndsTest {
    private val marks = (0 until 200).map { PersonMark(it * 1_000L, text = "ask $it") }
    private val rows = TranscriptGroups.group(
        (0 until 200).flatMap { k ->
            listOf(
                TranscriptEvent(seq = 2 * k + 1, kind = "user", text = "ask $k", at = k * 1_000L),
                TranscriptEvent(seq = 2 * k + 2, kind = "assistant", text = "answer $k"),
            )
        },
    )

    private class Rig(val list: LazyListState, val following: () -> Boolean)

    private fun ComposeUiTest.rig(first: Int, row: Dp, end: MutableState<Long> = mutableStateOf(200_000L), latch: Boolean = false): Rig {
        var list: LazyListState? = null
        var follow: Follow.State? = null
        setContent {
            val state = remember { LazyListState(first) }
            val drags = remember { MutableInteractionSource() }
            list = state
            val following = if (latch) {
                val f = FollowNewest(state, rows.size, revision = end.value, key = "s", scrollbar = drags)
                follow = f
                f.following
            } else {
                false
            }
            val index = remember(end.value) { PersonIndex(marks, size = end.value) }
            Row(Modifier.size(320.dp, 400.dp)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = state) {
                    items(rows.size) { Text("row $it", Modifier.height(row)) }
                }
                ConversationRuler(
                    index, rows, 0, start = 0, end = end.value, listState = state, touch = false,
                    onJump = {}, following = following, bandDrags = drags,
                )
            }
        }
        waitForIdle()
        return Rig(list!!) { follow?.following ?: false }
    }

    private fun ComposeUiTest.bandMid(): Float {
        val (top, h) = band() ?: error("no band drawn")
        return (top + h / 2f) / density.density
    }

    private fun ComposeUiTest.mouse(block: androidx.compose.ui.test.MouseInjectionScope.() -> Unit) {
        onNodeWithTag(RULER_TAG).performMouseInput(block)
        waitForIdle()
    }

    @Test
    fun `a band dragged up then back to the bottom returns a following session to its newest end and the latch re-arms`() = runComposeUiTest {
        // Tall answers: the rows on screen are a quarter of a message, so the band stands at its 24 dp minimum.
        val rig = rig(first = 399, row = 800.dp, latch = true)
        assertTrue(rig.following(), "control: the session follows its newest")
        val from = bandMid()
        mouse { moveTo(Offset(width / 2f, from.dp.toPx())); press() }
        mouse { moveTo(Offset(width / 2f, (from - 10f).dp.toPx())) }
        mouse { moveTo(Offset(width / 2f, 300.dp.toPx())) }
        assertTrue(rig.list.canScrollForward, "control: the band drag moved the conversation up")
        // Back down past the bottom of the strip, as one drags a scroll bar's thumb home.
        mouse { moveTo(Offset(width / 2f, 398.dp.toPx())) }
        val shortPx = rig.list.layoutInfo.let { info ->
            info.visibleItemsInfo.last().let { it.offset + it.size - info.viewportEndOffset }
        }
        mouse { release() }
        assertTrue(shortPx <= 1, "the band at the bottom of the strip leaves the conversation $shortPx px short of its newest end")
        assertTrue(rig.following(), "let go at the bottom, the session follows its newest again")
    }

    @Test
    fun `a band dragged back to the top of the strip brings the conversation back to its first row`() = runComposeUiTest {
        val rig = rig(first = 0, row = 800.dp)
        val from = bandMid()
        mouse { moveTo(Offset(width / 2f, from.dp.toPx())); press() }
        mouse { moveTo(Offset(width / 2f, (from + 10f).dp.toPx())) }
        mouse { moveTo(Offset(width / 2f, 100.dp.toPx())) }
        assertTrue(rig.list.firstVisibleItemIndex > 0, "control: the band drag moved the conversation down")
        mouse { moveTo(Offset(width / 2f, 1.dp.toPx())) }
        val at = rig.list.firstVisibleItemIndex to rig.list.firstVisibleItemScrollOffset
        mouse { release() }
        assertEquals(0 to 0, at, "the band at the top of the strip: the conversation's first row at the top (item, offset px)")
    }

    @Test
    fun `a band held still mid-drag stays under the mouse while the newest answer grows`() = runComposeUiTest {
        val end = mutableStateOf(200_000L)
        val rig = rig(first = 380, row = 40.dp, end = end)
        assertEquals(0, newer(), "control: the stretch shows the newest end")
        val from = bandMid()
        mouse { moveTo(Offset(width / 2f, from.dp.toPx())); press() }
        mouse { moveTo(Offset(width / 2f, (from + 10f).dp.toPx())) }
        val held = bandMid()
        assertTrue(abs(held - (from + 10f)) < 2f, "control: the band follows the mouse: $held dp")
        val row = rig.list.firstVisibleItemIndex
        // The session works on: its last answer grows by 60 kB, the mouse stays where it is.
        end.value = 260_000L
        waitForIdle()
        val after = bandMid()
        val rowAfter = rig.list.firstVisibleItemIndex
        // The gesture is still alive: a move goes on dragging the band.
        mouse { moveTo(Offset(width / 2f, (from + 12f).dp.toPx())) }
        val moved = bandMid()
        mouse { release() }
        assertTrue(abs(moved - (from + 12f)) < 2f, "control: the drag lived through the growth: $moved dp")
        assertTrue(
            abs(after - held) < 2f,
            "held still, the band slid from $held dp to $after dp under the mouse (list row $row then $rowAfter)",
        )
    }
}
