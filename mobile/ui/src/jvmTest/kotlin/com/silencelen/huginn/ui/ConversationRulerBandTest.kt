package com.silencelen.huginn.ui

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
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

/**
 * The ruler's band (D3d): a tinted thumb never shorter than 24 dp, with no
 * "earlier"/"newer" chips beside the ruler. On the desktop a mouse drag that
 * starts on the band scrolls the conversation, the band's middle under the mouse,
 * and pushed to an end it rolls the stretch on; a drag off the band, the wheel and
 * a click work as before, and the phone's strip is unchanged.
 */
@OptIn(ExperimentalTestApi::class)
class ConversationRulerBandTest {
    /** 200 messages of the person, one every 1000 bytes, each followed by an answer. */
    private val index = PersonIndex((0 until 200).map { PersonMark(it * 1_000L, text = "ask $it") }, size = 200_000)
    private val rows = TranscriptGroups.group(
        (0 until 200).flatMap { k ->
            listOf(
                TranscriptEvent(seq = 2 * k + 1, kind = "user", text = "ask $k", at = k * 1_000L),
                TranscriptEvent(seq = 2 * k + 2, kind = "assistant", text = "answer $k"),
            )
        },
    )

    private class Rig(val list: LazyListState, val seen: List<Interaction>)

    /** The session beside its 400 dp ruler, rows [row] tall, the list's first row at [first]. */
    private fun ComposeUiTest.rig(touch: Boolean, jumped: MutableList<PersonMark>, first: Int = 0, row: Dp = 40.dp): Rig {
        val seen = mutableListOf<Interaction>()
        var list: LazyListState? = null
        setContent {
            val state = remember { LazyListState(first) }
            val drags = remember { MutableInteractionSource() }
            LaunchedEffect(drags) { drags.interactions.collect { seen += it } }
            list = state
            Row(Modifier.size(320.dp, 400.dp)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = state) {
                    items(rows.size) { Text("row $it", Modifier.height(row)) }
                }
                ConversationRuler(
                    index, rows, 0, start = 0, end = 200_000, listState = state, touch = touch,
                    onJump = { jumped += it }, bandDrags = drags,
                )
            }
        }
        waitForIdle()
        return Rig(list!!, seen)
    }

    /** The band's middle as drawn, in dp from the strip's top. */
    private fun ComposeUiTest.bandMid(): Float {
        val (top, h) = band() ?: error("no band drawn")
        return (top + h / 2f) / density.density
    }

    @Test
    fun `no chips beside the ruler, and no "you are here" mark, though messages lie both ways`() = runComposeUiTest {
        rig(touch = false, jumped = mutableListOf(), first = 200)
        assertTrue(earlier() > 0 && newer() > 0, "control: the stretch has messages beyond both ends")
        onAllNodesWithText("earlier", substring = true).assertCountEquals(0)
        onAllNodesWithText("newer", substring = true).assertCountEquals(0)
        onAllNodesWithContentDescription("You are here", substring = true).assertCountEquals(0)
    }

    @Test
    fun `the band is a tinted thumb never shorter than 24 dp`() = runComposeUiTest {
        // One tall row on screen: half a message, a few dp on the ruler.
        rig(touch = false, jumped = mutableListOf(), first = 200, row = 400.dp)
        val (_, h) = band() ?: error("no band drawn")
        assertEquals(24f, h / density.density, 0.01f, "the band stands at its minimum")
        assertEquals(24.dp, BAND_MIN)
        assertEquals(0.28f, BAND_ALPHA)
        assertEquals(1.dp, BAND_BORDER)
        assertEquals(5.dp, BAND_RADIUS)
    }

    @Test
    fun `a drag that starts on the band scrolls the conversation with the band's middle under the mouse`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        val rig = rig(touch = false, jumped = jumped)
        val from = bandMid()
        assertEquals(0, earlier(), "control: the stretch starts at the first message")
        onNodeWithTag(RULER_TAG).performMouseInput {
            moveTo(Offset(width / 2f, from.dp.toPx()))
            press()
            moveTo(Offset(width / 2f, (from + 10f).dp.toPx()))
            moveTo(Offset(width / 2f, 200.dp.toPx()))
        }
        waitForIdle()
        // 384 dp show 27 messages of 1000 bytes; a middle at 200 dp is byte 13 500, so
        // the 400 dp list (5 messages) starts at byte 11 000: row 22.
        assertTrue(rig.list.firstVisibleItemIndex in 21..23, "the conversation follows the band: row ${rig.list.firstVisibleItemIndex}")
        assertTrue(abs(bandMid() - 200f) < 2f, "the band's middle stays under the mouse: ${bandMid()} dp")
        assertEquals(0, earlier(), "the stretch stays where it was")
        onNodeWithTag(RULER_TAG).performMouseInput { release() }
        waitForIdle()
        assertTrue(abs(bandMid() - 200f) < 2f, "let go, the band stays where it was put: ${bandMid()} dp")
        assertEquals(emptyList(), jumped, "a drag is no click")
        assertTrue(rig.seen.firstOrNull() is DragInteraction.Start && rig.seen.lastOrNull() is DragInteraction.Stop, "the drag is reported: ${rig.seen}")
    }

    @Test
    fun `a band pushed to an end stops there and the stretch rolls on, the conversation with it`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        val rig = rig(touch = false, jumped = jumped, first = 390)
        assertEquals(173, earlier(), "control: the newest stretch")
        val from = bandMid()
        onNodeWithTag(RULER_TAG).performMouseInput {
            moveTo(Offset(width / 2f, from.dp.toPx()))
            press()
            moveTo(Offset(width / 2f, (from - 10f).dp.toPx()))
            // Past where the band stops (its half height and a pixel from the top), inside the window.
            moveTo(Offset(width / 2f, 2.dp.toPx()))
        }
        waitForIdle()
        assertEquals(0, earlier(), "held past the top, the stretch rolled back to the first message")
        assertEquals(0, rig.list.firstVisibleItemIndex, "the conversation rolled back with it")
        val (top, _) = band() ?: error("no band drawn")
        assertTrue(top / density.density < 10f, "the band stopped at the top: ${top / density.density} dp")
        onNodeWithTag(RULER_TAG).performMouseInput { release() }
        waitForIdle()
        assertEquals(emptyList(), jumped, "a drag is no click")
    }

    @Test
    fun `a drag that starts off the band scrolls only the stretch`() = runComposeUiTest {
        val rig = rig(touch = false, jumped = mutableListOf())
        assertTrue(bandMid() < 60f, "control: the band is at the top, away from the drag")
        onNodeWithTag(RULER_TAG).performMouseInput {
            moveTo(Offset(width / 2f, 300.dp.toPx()))
            press()
            moveTo(Offset(width / 2f, 290.dp.toPx()))
            moveTo(Offset(width / 2f, 200.dp.toPx()))
            release()
        }
        waitForIdle()
        // 100 dp at 384 / 27 dp a message: 7 messages on.
        assertEquals(7, earlier())
        assertEquals(0, rig.list.firstVisibleItemIndex, "the conversation stays where it is")
        assertEquals(emptyList(), rig.seen, "no band drag is reported")
    }

    @Test
    fun `a click on the band without a drag jumps to the tick under it`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        val rig = rig(touch = false, jumped = jumped)
        // Message 2 stands at 8 + 384 x 2/27 dp, inside the band.
        val y = 8f + 384f * 2f / 27f
        val (top, h) = band() ?: error("no band drawn")
        assertTrue(y * density.density in top..(top + h), "control: the tick lies in the band")
        onNodeWithTag(RULER_TAG).performMouseInput { click(Offset(width / 2f, y.dp.toPx())) }
        waitForIdle()
        assertEquals(listOf(2_000L), jumped.map { it.at })
        assertEquals(0, rig.list.firstVisibleItemIndex, "a click moves nothing itself")
        assertEquals(emptyList(), rig.seen, "a click is no drag")
    }

    @Test
    fun `on the phone a drag from the band scrubs and lifts to the tick under the finger, no chips`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        val rig = rig(touch = true, jumped = jumped)
        val from = bandMid()
        // 384 dp show 19 messages on the phone: 190 dp is message 9.
        onNodeWithTag(RULER_TAG).performTouchInput {
            down(Offset(width / 2f, from.dp.toPx()))
            moveTo(Offset(width / 2f, 120.dp.toPx()))
            moveTo(Offset(width / 2f, 190.dp.toPx()))
        }
        onAllNodesWithText("ask 9").assertCountEquals(1)
        assertEquals(0, rig.list.firstVisibleItemIndex, "the finger scrubs; the conversation stays")
        onNodeWithTag(RULER_TAG).performTouchInput { up() }
        waitForIdle()
        assertEquals(listOf(9_000L), jumped.map { it.at })
        assertEquals(emptyList(), rig.seen, "the phone drags no band")
        onAllNodesWithText("earlier", substring = true).assertCountEquals(0)
    }
}
