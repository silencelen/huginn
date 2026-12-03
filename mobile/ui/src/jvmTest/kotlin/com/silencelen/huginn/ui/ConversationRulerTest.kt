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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The ruler on a real list: a mouse hovers a tick for its first words and clicks
 * to jump, nothing away from a tick; a finger scrubs the strip with the label
 * following and jumps on lifting; no messages draws no ruler.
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
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, 0.5f)) }
        onNodeWithText("middle ask").assertExists()
        onNodeWithText("Message 2 of 3").assertExists()
        onNodeWithTag(RULER_TAG).performMouseInput { click(percentOffset(0.5f, 0.5f)) }
        waitForIdle()
        assertEquals(listOf(500L), jumped.map { it.at })
        onNodeWithTag(RULER_TAG).performMouseInput { moveTo(percentOffset(0.5f, 0.3f)) }
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
        onNodeWithTag(RULER_TAG).performMouseInput { click(percentOffset(0.5f, 0.3f)) }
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
        strip.performMouseInput { moveTo(percentOffset(0.5f, 0.5f)) }
        onNodeWithText("middle ask").assertExists()
        end.longValue = 1_100L
        waitForIdle()
        strip.performMouseInput { moveTo(percentOffset(0.5f, 500f / 1_100f)) }
        onNodeWithText("middle ask").assertExists()
        end.longValue = 1_200L
        waitForIdle()
        strip.performMouseInput { click(percentOffset(0.5f, 500f / 1_200f)) }
        waitForIdle()
        assertEquals(listOf(500L), jumped.map { it.at })
        strip.performMouseInput { moveTo(percentOffset(0.5f, 0.25f)) }
        onNodeWithTag(RULER_TIP_TAG).assertDoesNotExist()
    }
}
