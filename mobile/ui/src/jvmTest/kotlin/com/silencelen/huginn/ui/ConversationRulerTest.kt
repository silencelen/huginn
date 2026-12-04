package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The ruler on a real list: a mouse hovers a tick for its first words and clicks
 * to jump, nothing away from a tick; a finger scrubs the strip with the label
 * following and jumps on lifting; no messages draws no ruler. On a long session
 * (D3c) it shows a stretch of the newest messages that follows the conversation,
 * and the wheel, a mouse drag, a finger held at an end and the chips scroll it
 * back for more without moving the conversation.
 */
@OptIn(ExperimentalTestApi::class)
class ConversationRulerTest {

    private val index = PersonIndex(
        listOf(PersonMark(100, text = "first ask"), PersonMark(500, text = "middle ask"), PersonMark(900, text = "last ask")),
        size = 1_000,
    )
    private val rows = TranscriptGroups.group(
        (1..30).map { TranscriptEvent(seq = it, kind = "assistant", text = "row $it") },
    )

    /**
     * Where message [k] of [idx] stands on the 400 dp ruler these tests draw, as a
     * fraction from its top, while the whole of a short session fits ([RulerStretch]).
     */
    private fun place(idx: PersonIndex, end: Long, k: Int, touch: Boolean): Float {
        val r = RulerStretch(idx.messages.map { it.at }, RulerMarks.total(idx, end))
        val n = RulerStretch.size(400f, 8f, if (touch) 20f else 14f, r.count)
        return r.y(idx.messages[k].at.toDouble(), 0.0, n, 400f, 8f) / 400f
    }

    private fun androidx.compose.ui.test.ComposeUiTest.ruler(touch: Boolean, idx: PersonIndex, jumped: MutableList<PersonMark>) {
        setContent {
            Row(Modifier.size(320.dp, 400.dp)) {
                val state = LazyListState()
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = state) {
                    items(rows.size) { Text("row $it", Modifier.height(40.dp)) }
                }
                ConversationRuler(idx, rows, 0, start = 600, end = 1_000, listState = state, touch = touch, onJump = { jumped += it })
            }
        }
    }

    @Test
    fun `a mouse hovers a tick for its first words and clicks it to jump, and nothing between ticks`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        ruler(touch = false, idx = index, jumped = jumped)
        val middle = place(index, 1_000, 1, touch = false)
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, middle)) }
        onNodeWithText("middle ask").assertExists()
        onNodeWithText("Message 2 of 3").assertExists()
        onNodeWithTag(RULER_TAG).performMouseInput { click(percentOffset(0.5f, middle)) }
        waitForIdle()
        assertEquals(listOf(500L), jumped.map { it.at })
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, 0.27f)) }
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
        onNodeWithTag(RULER_TAG).performMouseInput { click(percentOffset(0.5f, 0.27f)) }
        waitForIdle()
        assertEquals(listOf(500L), jumped.map { it.at }, "a click away from every tick jumps nowhere")
    }

    @Test
    fun `a finger scrubs the strip with the label following and jumps where it lifts`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        ruler(touch = true, idx = index, jumped = jumped)
        onNodeWithTag(RULER_TAG).performTouchInput { down(percentOffset(0.5f, 0.12f)) }
        onNodeWithText("first ask").assertExists()
        onNodeWithTag(RULER_TAG).performTouchInput { moveTo(percentOffset(0.5f, 0.8f)) }
        onNodeWithText("last ask").assertExists()
        assertEquals(emptyList(), jumped, "no jump while the finger is down")
        onNodeWithTag(RULER_TAG).performTouchInput { up() }
        waitForIdle()
        assertEquals(listOf(900L), jumped.map { it.at })
    }

    @Test
    fun `an index with no messages draws no ticks to touch`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        ruler(touch = true, idx = PersonIndex(size = 1_000), jumped = jumped)
        onNodeWithTag(RULER_TAG).performTouchInput { down(percentOffset(0.5f, 0.5f)); up() }
        waitForIdle()
        assertEquals(emptyList(), jumped)
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
    }

    /**
     * The ruler as the apps hold it, with what moves under a finger as state the
     * test changes mid-gesture: the index, the window's end (a working session's
     * tail grows every poll) and the screen's density. [cancelLift] makes the next
     * release arrive already consumed, which is how a platform cancel (Android's
     * ACTION_CANCEL) reaches the strip.
     */
    private fun ComposeUiTest.live(
        idx: MutableState<PersonIndex>,
        end: MutableLongState,
        jumped: MutableList<PersonMark>,
        touch: Boolean = true,
        scale: MutableFloatState = mutableFloatStateOf(1f),
        cancelLift: MutableState<Boolean> = mutableStateOf(false),
    ) {
        setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density * scale.floatValue, base.fontScale)) {
                Row(
                    Modifier.size(320.dp, 400.dp).pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                if (cancelLift.value && e.type == PointerEventType.Release) e.changes.forEach { it.consume() }
                            }
                        }
                    },
                ) {
                    val state = remember { LazyListState() }
                    LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = state) {
                        items(rows.size) { Text("row $it", Modifier.height(40.dp)) }
                    }
                    ConversationRuler(idx.value, rows, 0, start = 600, end = end.longValue, listState = state, touch = touch, onJump = { jumped += it })
                }
            }
        }
    }

    @Test
    fun `a drag goes on while the conversation grows under it and lifts to the tick under the finger as the ruler is then`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        val end = mutableLongStateOf(1_000L)
        live(mutableStateOf(index), end, jumped)
        val strip = onNodeWithTag(RULER_TAG)
        strip.performTouchInput { down(percentOffset(0.5f, 0.12f)) }
        onNodeWithText("first ask").assertExists()
        // A working session: each tail poll moves the window's end, and so the
        // ruler's total, between one step of the drag and the next.
        for ((grown, y) in listOf(1_250L to 0.2f, 1_500L to 0.3f, 1_750L to 0.4f, 1_900L to 0.45f)) {
            end.longValue = grown
            waitForIdle()
            strip.performTouchInput { moveTo(percentOffset(0.5f, y)) }
        }
        end.longValue = 2_000L
        waitForIdle()
        // 0.45 down the strip was "middle ask" (500 of 1000) when the drag began; it is "last ask" (900 of 2000) now.
        onNodeWithText("last ask").assertExists()
        assertEquals(emptyList(), jumped, "no jump while the finger is down")
        strip.performTouchInput { up() }
        waitForIdle()
        assertEquals(listOf(900L), jumped.map { it.at })
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
    }

    @Test
    fun `a drag goes on while a new index arrives under it, its label and its lift on the new ticks`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        val idx = mutableStateOf(index)
        live(idx, mutableLongStateOf(1_000L), jumped)
        val strip = onNodeWithTag(RULER_TAG)
        strip.performTouchInput { down(percentOffset(0.5f, 0.8f)); moveTo(percentOffset(0.5f, 0.32f)) }
        onNodeWithText("middle ask").assertExists()
        // The finger still; the index comes in with a message at 300 it did not have.
        idx.value = PersonIndex(listOf(index.messages[0], PersonMark(300, text = "newer ask")) + index.messages.drop(1), size = 1_000)
        waitForIdle()
        onNodeWithText("newer ask").assertExists()
        onNodeWithText("Message 2 of 4").assertExists()
        strip.performTouchInput { up() }
        waitForIdle()
        assertEquals(listOf(300L), jumped.map { it.at })
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
    }

    @Test
    fun `a cancelled drag takes its label down at once and jumps nowhere`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        val scale = mutableFloatStateOf(1f)
        val cancelLift = mutableStateOf(false)
        live(mutableStateOf(index), mutableLongStateOf(1_000L), jumped, scale = scale, cancelLift = cancelLift)
        val strip = onNodeWithTag(RULER_TAG)
        // The platform takes the gesture back: its release comes already consumed.
        strip.performTouchInput { down(percentOffset(0.5f, 0.5f)) }
        onNodeWithText("middle ask").assertExists()
        cancelLift.value = true
        waitForIdle()
        strip.performTouchInput { up() }
        waitForIdle()
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
        assertEquals(emptyList(), jumped, "a cancel is no lift")
        cancelLift.value = false
        waitForIdle()
        // The strip's own gesture cancelled under the finger: a new density (a Fold
        // opening) restarts every pointer handler on the screen.
        strip.performTouchInput { down(percentOffset(0.5f, 0.12f)) }
        onNodeWithText("first ask").assertExists()
        scale.floatValue = 1.5f
        waitForIdle()
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
        strip.performTouchInput { up() }
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
        assertEquals(emptyList(), jumped)
    }

    @Test
    fun `a mouse still hovers and clicks while the conversation grows`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        val end = mutableLongStateOf(1_000L)
        live(mutableStateOf(index), end, jumped, touch = false)
        val strip = onNodeWithTag(RULER_TAG)
        strip.performMouseInput { moveTo(percentOffset(0.5f, place(index, 1_000, 1, touch = false))) }
        onNodeWithText("middle ask").assertExists()
        end.longValue = 1_100L
        waitForIdle()
        strip.performMouseInput { moveTo(percentOffset(0.5f, place(index, 1_100, 1, touch = false))) }
        onNodeWithText("middle ask").assertExists()
        end.longValue = 1_200L
        waitForIdle()
        strip.performMouseInput { click(percentOffset(0.5f, place(index, 1_200, 1, touch = false))) }
        waitForIdle()
        assertEquals(listOf(500L), jumped.map { it.at })
        strip.performMouseInput { moveTo(percentOffset(0.5f, 0.25f)) }
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
    }

    // ---------------------------------------------------------------- a long session (D3c)

    /** 200 messages of the person, one every 1000 bytes, each followed by an answer: 400 rows of 40 dp. */
    private val longIndex = PersonIndex((0 until 200).map { PersonMark(it * 1_000L, text = "ask $it") }, size = 200_000)
    private val longRows = TranscriptGroups.group(
        (0 until 200).flatMap { k ->
            listOf(
                TranscriptEvent(seq = 2 * k + 1, kind = "user", text = "ask $k", at = k * 1_000L),
                TranscriptEvent(seq = 2 * k + 2, kind = "assistant", text = "answer $k"),
            )
        },
    )

    private class Rig(val list: LazyListState, val scope: CoroutineScope)

    /** The long session beside its ruler, the list's first row at [first]. */
    private fun ComposeUiTest.long(
        touch: Boolean,
        jumped: MutableList<PersonMark>,
        first: Int = 0,
        height: Dp = 400.dp,
        following: State<Boolean> = mutableStateOf(false),
    ): Rig {
        var rig: Rig? = null
        setContent {
            val state = remember { LazyListState(first) }
            rig = Rig(state, rememberCoroutineScope())
            Row(Modifier.size(320.dp, height)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = state) {
                    items(longRows.size) { Text("row $it", Modifier.height(40.dp)) }
                }
                ConversationRuler(
                    longIndex, longRows, 0, start = 0, end = 200_000, listState = state, touch = touch,
                    onJump = { jumped += it }, following = following.value,
                )
            }
        }
        waitForIdle()
        return rig!!
    }

    private fun ComposeUiTest.scrollList(rig: Rig, to: Int) {
        rig.scope.launch { rig.list.scrollToItem(to) }
        waitForIdle()
    }

    /** Where message [k] stands on the long session's 400 dp ruler when its stretch starts at [s]. */
    private fun longY(k: Int, s: Double, touch: Boolean): Float {
        val r = RulerStretch(longIndex.messages.map { it.at }, 200_000)
        val n = RulerStretch.size(400f, 8f, if (touch) 20f else 14f, r.count)
        return r.y(k * 1_000.0, s, n, 400f, 8f)
    }

    @Test
    fun `a long session shows the newest stretch, as many messages as fit the ruler's height`() {
        // At the end of the conversation: 400 dp on a desk is (400 - 16) / 14 = 27 of 200.
        runComposeUiTest {
            long(touch = false, jumped = mutableListOf(), first = 390)
            onNodeWithText("↑ 173 earlier").assertExists()
            onNodeWithText("newer", substring = true).assertDoesNotExist()
        }
        // The phone's strip, 20 dp a message: 19.
        runComposeUiTest {
            long(touch = true, jumped = mutableListOf(), first = 390)
            onNodeWithText("↑ 181 earlier").assertExists()
        }
        // A 700 dp pane on a desk (the test's window is smaller than 900): 684 / 14 = 48.
        runComposeUiTest {
            long(touch = false, jumped = mutableListOf(), first = 390, height = 700.dp)
            onNodeWithText("↑ 152 earlier").assertExists()
        }
    }

    @Test
    fun `the stretch follows the conversation as it scrolls`() = runComposeUiTest {
        val rig = long(touch = false, jumped = mutableListOf())
        // At the top: the stretch is the oldest 27.
        onNodeWithText("↓ 173 newer").assertExists()
        onNodeWithText("earlier", substring = true).assertDoesNotExist()
        // Rows 200 to 210 are messages 100 to 105: the stretch ends three past them.
        scrollList(rig, 200)
        onNodeWithText("↑ 81 earlier").assertExists()
        onNodeWithText("↓ 92 newer").assertExists()
        scrollList(rig, 390)
        onNodeWithText("↑ 173 earlier").assertExists()
        onNodeWithText("newer", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the wheel and a mouse drag scroll the stretch and leave the conversation where it is`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        val rig = long(touch = false, jumped = jumped)
        val strip = onNodeWithTag(RULER_TAG)
        // Three notches down: 3 x 100 dp / (384 / 27 dp a message) x 0.4 = 8.4 messages on.
        strip.performMouseInput { moveTo(percentOffset(0.5f, 0.5f)); scroll(3f) }
        waitForIdle()
        onNodeWithText("↑ 8 earlier").assertExists()
        assertEquals(0, rig.list.firstVisibleItemIndex, "the wheel on the ruler leaves the conversation be")
        // A drag 100 dp up carries the stretch 7 messages further on.
        strip.performMouseInput {
            moveTo(Offset(width / 2f, 300.dp.toPx()))
            press()
            moveTo(Offset(width / 2f, 290.dp.toPx()))
            moveTo(Offset(width / 2f, 200.dp.toPx()))
            release()
        }
        waitForIdle()
        onNodeWithText("↑ 15 earlier").assertExists()
        assertEquals(0, rig.list.firstVisibleItemIndex, "a drag on the ruler leaves the conversation be")
        assertEquals(emptyList(), jumped, "a drag is no click")
        // A click with no drag jumps to the tick under it, as the stretch now is.
        val y = longY(30, 8.4375 + 100 / (384.0 / 27), touch = false)
        strip.performMouseInput { moveTo(Offset(width / 2f, y.dp.toPx())) }
        onNodeWithText("ask 30").assertExists()
        onNodeWithText("Message 31 of 200", substring = true).assertExists()
        strip.performMouseInput { click(Offset(width / 2f, y.dp.toPx())) }
        waitForIdle()
        assertEquals(listOf(30_000L), jumped.map { it.at })
    }

    @Test
    fun `the chips page the stretch, and the one toward the rows on screen brings them back`() = runComposeUiTest {
        val rig = long(touch = false, jumped = mutableListOf())
        onNodeWithText("↓ 173 newer").performClick()
        waitForIdle()
        // Paged by 27 - 2: the rows on screen (messages 0 to 5) are now above the stretch.
        onNodeWithText("↑ 25 earlier").assertExists()
        onNodeWithText("↓ 148 newer").assertExists()
        onNodeWithTag(RULER_HERE_TAG, useUnmergedTree = true).assertExists()
        onNodeWithText("↓ 148 newer").performClick()
        waitForIdle()
        onNodeWithText("↑ 50 earlier").assertExists()
        // Toward the rows on screen: straight back to them, not one page.
        onNodeWithText("↑ 50 earlier").performClick()
        waitForIdle()
        onNodeWithText("earlier", substring = true).assertDoesNotExist()
        onNodeWithText("↓ 173 newer").assertExists()
        onNodeWithTag(RULER_HERE_TAG, useUnmergedTree = true).assertDoesNotExist()
        assertEquals(0, rig.list.firstVisibleItemIndex, "the chips leave the conversation be")
    }

    @Test
    fun `a finger rolls the stretch on held at an end and lifts to the tick under it, its label then cleared`() = runComposeUiTest {
        val jumped = mutableListOf<PersonMark>()
        long(touch = true, jumped = jumped)
        val strip = onNodeWithTag(RULER_TAG)
        strip.performTouchInput { down(Offset(width / 2f, longY(9, 0.0, touch = true).dp.toPx())) }
        onNodeWithText("ask 9").assertExists()
        // Held in the bottom end zone: the stretch rolls on to the newest.
        strip.performTouchInput { moveTo(Offset(width / 2f, 398.dp.toPx())) }
        waitForIdle()
        onNodeWithText("↑ 181 earlier").assertExists()
        onNodeWithText("ask 199").assertExists()
        assertEquals(emptyList(), jumped, "no jump while the finger is down")
        strip.performTouchInput { up() }
        waitForIdle()
        assertEquals(listOf(199_000L), jumped.map { it.at })
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
    }

    @Test
    fun `the tail's own scrolling leaves a stretch the person moved, their scrolling brings it back`() = runComposeUiTest {
        val following = mutableStateOf(true)
        val rig = long(touch = false, jumped = mutableListOf(), first = 380, following = following)
        onNodeWithText("↑ 173 earlier").assertExists()
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, 0.5f)); scroll(-3f) }
        waitForIdle()
        onNodeWithText("↑ 165 earlier").assertExists()
        // Following a working session's tail: the list moves under the reader's eyes.
        scrollList(rig, 381)
        onNodeWithText("↑ 165 earlier").assertExists()
        // The reader scrolls the conversation: the stretch comes back to the rows on screen.
        following.value = false
        waitForIdle()
        scrollList(rig, 382)
        onNodeWithText("↑ 172 earlier").assertExists()
    }
}
