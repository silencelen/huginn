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

/** A tool's output is folded until somebody opens it: while it runs, when it ends, and after the conversation is opened again. */
@OptIn(ExperimentalTestApi::class)
class OneRuleForOutputTest {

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
    fun `an output without its call is folded too and shows its first line`() = runComposeUiTest {
        setContent { Rows(listOf(late)) }
        assertEquals(1, count("first line"))
        assertEquals(0, count("second line"), "it lies open")
        onNodeWithText("first line", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(1, count("second line"))
    }

    @Test
    fun `nothing moves when a tool ends`() {
        for (size in listOf(0.85f, 1f, 1.5f)) runComposeUiTest {
            var events by mutableStateOf(listOf(call))
            setContent { Rows(events, size) }
            val before = top("what comes after")
            for (more in listOf(listOf(call, late), listOf(call.copy(result = "first line", ok = true)))) {
                events = more
                waitForIdle()
                assertEquals(before, top("what comes after"), "at $size")
            }
        }
    }

    @Test
    fun `an item under another one stands further in`() = runComposeUiTest {
        setContent { HuginnTheme(darkTheme = true, rootSurface = true) { MarkdownText("1. pears\n   - a valve\n     - a seat\n2. apples") } }
        assertTrue(left("a valve") >= left("pears"), "${left("a valve")} is left of ${left("pears")}")
        assertTrue(left("a seat") > left("a valve"))
        assertEquals(left("pears"), left("apples"))
    }

    @Test
    fun `a stop is said in plain words`() = runComposeUiTest {
        setContent { Rows(listOf(TranscriptEvent(seq = 1, kind = "user", text = "[Request interrupted by user for tool use]"))) }
        assertEquals(1, count("You stopped this"))
        assertEquals(0, count("Request interrupted"))
    }
}
