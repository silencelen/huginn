package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.ui.session.STATUS_BAR_HEIGHT
import com.silencelen.huginn.desktop.ui.session.STATUS_BAR_TAG
import com.silencelen.huginn.desktop.ui.session.StatusBar
import kotlin.test.Test
import kotlin.test.assertEquals

/** The bar above the composer: one fixed line, not a control, never moves the conversation. */
@OptIn(ExperimentalTestApi::class)
class StatusBarTest {

    @Test
    fun `the bar is one fixed height whether empty short or long`() = runComposeUiTest {
        var sentence by mutableStateOf<String?>(null)
        setContent {
            Column(Modifier.width(300.dp)) {
                StatusBar(sentence, live = false)
            }
        }
        onNodeWithTag(STATUS_BAR_TAG).assertHeightIsEqualTo(STATUS_BAR_HEIGHT)
        sentence = "Crafting response…"
        waitForIdle()
        onNodeWithTag(STATUS_BAR_TAG).assertHeightIsEqualTo(STATUS_BAR_HEIGHT)
        sentence = "Waiting for 24 background agents to finish and then some more words to overflow the line"
        waitForIdle()
        onNodeWithTag(STATUS_BAR_TAG).assertHeightIsEqualTo(STATUS_BAR_HEIGHT)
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
    fun `the conversation's bottom edge does not move when the sentence appears`() = runComposeUiTest {
        var sentence by mutableStateOf<String?>(null)
        setContent {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.testTag("convo").fillMaxWidth().weight(1f))
                StatusBar(sentence, live = false)
            }
        }
        val before = onNodeWithTag("convo").getUnclippedBoundsInRoot()
        sentence = "Crafting response…"
        waitForIdle()
        val after = onNodeWithTag("convo").getUnclippedBoundsInRoot()
        assertEquals(before.bottom, after.bottom)
        assertEquals(before.top, after.top)
    }
}
