package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What somebody has opened in a conversation by hand stays open, and nothing else does. */
@OptIn(ExperimentalTestApi::class)
class OpenedRowsTest {

    private val call = TranscriptEvent(seq = 7, kind = "tool", ts = 100, name = "Bash", input = "make all", toolId = "t1")
    private val late = TranscriptEvent(seq = 8, kind = "tool_result", ts = 130, result = "first line\nsecond line", ok = true, toolId = "t1")

    private fun ComposeUiTest.count(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun ComposeUiTest.top(words: String) = onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
    private fun ComposeUiTest.left(words: String) = onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left

    @Composable
    private fun Rows(events: List<TranscriptEvent>, size: Float = 1f) = HuginnTheme(darkTheme = true, rootSurface = true) {
        CompositionLocalProvider(LocalDensity provides Density(1f, size)) {
            Column(Modifier.width(600.dp)) {
                TranscriptGroups.group(events).forEach { TranscriptRowItem(it, onCopy = {}) }
                Text("what comes after")
            }
        }
    }

    @Test
    fun `what somebody opened stays open while they are elsewhere and under other numbers`() = runComposeUiTest {
        val held = OpenedRows()
        var there by mutableStateOf(true)
        var events by mutableStateOf(listOf(call.copy(seq = 1, input = "ls", result = "another one", ok = true), call.copy(result = "first line\nsecond line", ok = true)))
        setContent { CompositionLocalProvider(LocalOpenedRows provides held) { if (there) Rows(events) } }
        assertEquals(0, count("second line"))
        onNodeWithText("make all", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(1, count("second line"))
        there = false
        waitForIdle()
        there = true
        waitForIdle()
        assertEquals(1, count("second line"), "another tab closed it")
        // The page has moved on by a row: this one has the number the other one had.
        events = listOf(call.copy(seq = 1, result = "first line\nsecond line", ok = true), call.copy(seq = 7, ts = 200, input = "ls again", result = "third", ok = true))
        waitForIdle()
        assertEquals(1, count("second line"))
        assertEquals(0, count("third"), "another one's output lies open")
        onNodeWithText("make all", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(0, count("second line"))
    }

    @Test
    fun `an output that ends while its row is open by hand comes in there`() = runComposeUiTest {
        val held = OpenedRows()
        var events by mutableStateOf(listOf(call, late))
        setContent { CompositionLocalProvider(LocalOpenedRows provides held) { Rows(events) } }
        onNodeWithText("make all", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(1, count("second line"))
        // Read afresh, the server has the two in one.
        events = listOf(call.copy(result = late.result, ok = true, toolId = null))
        waitForIdle()
        assertEquals(1, count("second line"))
    }
}
