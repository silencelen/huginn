package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.ui.session.STATUS_BAR_HEIGHT
import com.silencelen.huginn.desktop.ui.session.STATUS_BAR_TAG
import com.silencelen.huginn.desktop.ui.session.StatusBar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The status line: one line laid over the conversation's bottom edge, nothing at all
 * while it has nothing to say, not a control. (Was: a slot of fixed height, reserved
 * and blank when idle, which drew as an empty band above the chips; 2026-12-06.)
 */
@OptIn(ExperimentalTestApi::class)
class StatusBarTest {

    @Test
    fun `nothing is drawn while there is nothing to say`() = runComposeUiTest {
        var sentence by mutableStateOf<String?>("Crafting response…")
        setContent {
            Column(Modifier.width(300.dp)) {
                StatusBar(sentence, live = false)
            }
        }
        onNodeWithTag(STATUS_BAR_TAG).assertHeightIsEqualTo(STATUS_BAR_HEIGHT)
        sentence = null
        waitForIdle()
        onNodeWithTag(STATUS_BAR_TAG).assertDoesNotExist()
    }

    @Test
    fun `the line is one fixed height short or long, and a long one ends in an ellipsis`() = runComposeUiTest {
        var sentence by mutableStateOf("Crafting response…")
        setContent {
            Column(Modifier.width(300.dp)) {
                StatusBar(sentence, live = false)
            }
        }
        onNodeWithTag(STATUS_BAR_TAG).assertHeightIsEqualTo(STATUS_BAR_HEIGHT)
        sentence = LONG
        waitForIdle()
        onNodeWithTag(STATUS_BAR_TAG).assertHeightIsEqualTo(STATUS_BAR_HEIGHT)
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(LONG).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val text = layouts.single()
        assertEquals(1, text.lineCount, "the sentence wraps")
        // Skiko's isLineEllipsized answers false even for a cut line: ask what was cut and how.
        assertTrue(text.multiParagraph.didExceedMaxLines, "the long sentence was not cut at all")
        assertEquals(TextOverflow.Ellipsis, text.layoutInput.overflow, "a long sentence is cut without an ellipsis")
    }

    @Test
    fun `the bar is not a control and has no detail or hide mark`() = runComposeUiTest {
        setContent { StatusBar("Waiting for 4 background agents to finish", live = false) }
        onNodeWithTag(STATUS_BAR_TAG).assertHasNoClickAction()
        onNodeWithText("detail").assertDoesNotExist()
        onNodeWithText("hide").assertDoesNotExist()
        onNodeWithText("Waiting for 4 background agents to finish").assertExists()
    }

    @Test
    fun `the line lies over the conversation's bottom edge and moves nothing`() = runComposeUiTest {
        var sentence by mutableStateOf<String?>(null)
        setContent {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.testTag("convo").fillMaxSize())
                StatusBar(sentence, live = false, Modifier.align(Alignment.BottomStart))
            }
        }
        val before = onNodeWithTag("convo").getUnclippedBoundsInRoot()
        sentence = "Crafting response…"
        waitForIdle()
        val after = onNodeWithTag("convo").getUnclippedBoundsInRoot()
        assertEquals(before, after)
        val line = onNodeWithTag(STATUS_BAR_TAG).getUnclippedBoundsInRoot()
        assertTrue(line.top < after.bottom && line.bottom <= after.bottom, "the line is not over the conversation's edge")
        sentence = null
        waitForIdle()
        assertEquals(before, onNodeWithTag("convo").getUnclippedBoundsInRoot())
    }

    private companion object {
        const val LONG = "Waiting for 24 background agents to finish and then some more words to overflow the line"
    }
}
