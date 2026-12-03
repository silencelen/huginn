package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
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
}
