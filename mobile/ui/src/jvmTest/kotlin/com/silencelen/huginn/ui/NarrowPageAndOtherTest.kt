package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Scratchpad
import com.silencelen.huginn.data.ScratchpadSaver
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A page beside a conversation, and the free answer to a question. */
@OptIn(ExperimentalTestApi::class)
class NarrowPageAndOtherTest {

    @Test
    fun `whether a page is saved stands on one line however narrow it is`() {
        for (size in listOf(1f, 1.5f)) for ((width, state) in listOf(220 to ScratchpadSaver.State.SAVED, 300 to ScratchpadSaver.State.FAILED, 360 to ScratchpadSaver.State.SAVED, 700 to ScratchpadSaver.State.SAVED)) runComposeUiTest {
            val pad = Scratchpad(id = "p", name = "Main", content = "x", main = true)
            setContent {
                HuginnTheme(darkTheme = true, rootSurface = true) {
                    CompositionLocalProvider(LocalDensity provides Density(1f, size)) {
                        Box { Box(Modifier.size(width.dp, 500.dp)) {
                            ScratchpadEditorView(pad, listOf(pad), state, note = null, onEdit = {}, onSwitch = {}, onDismissNote = {}, sendHereLabel = "Send to this chat", onSendHere = {}, onSendElsewhere = {})
                        } }
                    }
                }
            }
            val laid = mutableListOf<TextLayoutResult>()
            val node = onNodeWithText(saveWords(state), useUnmergedTree = true).fetchSemanticsNode()
            node.config[SemanticsActions.GetTextLayoutResult].action!!(laid)
            assertEquals(1, laid.single().lineCount, "$width at $size")
            assertTrue(!laid.single().hasVisualOverflow, "$width at $size: cut")
            for (button in listOf("Send to…", "Send to this chat")) {
                val at = onNodeWithText(button, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                assertTrue(at.right <= width && at.bottom <= 500f && at.width > 20f, "$width at $size: $button is at $at")
            }
        }
    }

    private val asks = Json { ignoreUnknownKeys = true }.decodeFromString(
        SessionQuestion.serializer(),
        """{"id":"q","kind":"ask","toolName":"AskUserQuestion","fingerprint":"f","bound":true,"input":{"questions":[{"question":"Which one?","header":"One","options":[{"label":"This"},{"label":"That"}]}]}}""",
    )

    @Test
    fun `Escape closes the free answer and nothing else, and Tab goes on from it`() = runComposeUiTest {
        var draft by mutableStateOf(QuestionDraft.of(asks))
        val outside = mutableListOf<Key>()
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                Column(Modifier.onKeyEvent { outside += it.key; false }) {
                    QuestionCard(asks, answering = false, note = null, draft = draft, onDraft = { draft = it }, onAnswer = {}, nowMs = 0)
                }
            }
        }
        onNodeWithText("Other…", useUnmergedTree = true).performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performClick()
        onNode(hasSetTextAction()).performTextInput("a third one")
        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertEquals("a third one", draft.typed, "Tab was typed into it")
        assertEquals(0, onAllNodes(hasSetTextAction().and(isFocused())).fetchSemanticsNodes().size, "Tab stays in it")
        onNode(hasSetTextAction()).performClick()
        outside.clear()
        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(false, draft.otherOpen)
        assertEquals(emptyList(), outside.filter { it == Key.Escape }, "Escape went on to what is round it")
        assertEquals("a third one", draft.typed, "what was typed is there when it is opened again")
        assertEquals(1, onAllNodesWithText("Other…", useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
