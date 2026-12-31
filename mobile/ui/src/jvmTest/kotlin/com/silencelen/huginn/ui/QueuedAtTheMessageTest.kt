package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.HeldMessage
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.TypingState
import com.silencelen.huginn.ui.system.LocalKeyboardAtHand
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What became of a message that waits is said at that message, and its field has the keyboard once somebody has opened it. */
@OptIn(ExperimentalTestApi::class)
class QueuedAtTheMessageTest {
    private val book = QueuedDraftBook()
    private var there by mutableStateOf(true)
    private val now = 1_760_000_000_000L

    private fun ComposeUiTest.conversation(keyboard: Boolean = true, answer: QueueEditResult = QueueEditResult(ok = false, result = QueueEditResult.NOT_WHOLE)) {
        setContent {
            CompositionLocalProvider(LocalKeyboardAtHand provides keyboard) {
                HuginnTheme(darkTheme = true, rootSurface = true) {
                    val on = rememberQueuedMessages("s", chat = false, onDelete = { answer }, onEdit = { _, _ -> answer }, polled = mutableStateOf<CcQueue?>(null), book = book, onTakeBack = { _, _ -> }, onChange = { _, _, _ -> answer })
                    CompositionLocalProvider(LocalQueuedMessages provides on) {
                        Column(Modifier.width(390.dp)) {
                            QueuedEdits.withQueued(emptyList(), on.queue).forEach { ev -> key(ev.seq) { if (there || "orchard" !in ev.text.orEmpty()) TranscriptEventItem(ev, onCopy = {}) } }
                            QueuedEditNotes(on, onCopy = {})
                        }
                    }
                }
            }
        }
        waitForIdle()
        book.holds("s", TypingState(queued = 2, blockedBy = "attention", held = listOf("aaaaaaaaaaaa" to "water the orchard", "bbbbbbbbbbbb" to "and the roses").map { (id, text) -> HeldMessage(id = id, text = text, textLength = text.length, sentAt = now, canChange = true) }), now + 2_000)
        waitForIdle()
    }
    private fun ComposeUiTest.at(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().map { it.positionInRoot.y }
    private fun ComposeUiTest.press(words: String) { onAllNodesWithText(words, useUnmergedTree = true)[0].performClick(); waitForIdle() }
    private fun ComposeUiTest.withKeyboard() = onAllNodes(isFocused() and hasSetTextAction()).fetchSemanticsNodes()

    @Test fun `a message that was not taken back says so itself, and once`() = runComposeUiTest {
        conversation()
        press("Take back")
        val said = at(QueuedEdits.NOT_WHOLE)
        assertEquals(1, said.size); assertTrue(said[0] > at("water the orchard")[0] && said[0] < at("and the roses")[0], "$said")
        press("Dismiss"); assertEquals(0, at(QueuedEdits.NOT_WHOLE).size)
    }

    @Test fun `where the message is not on the page the end of the conversation says it`() = runComposeUiTest {
        conversation()
        press("Take back"); there = false; waitForIdle()
        val said = at(QueuedEdits.NOT_WHOLE)
        assertEquals(1, said.size); assertTrue(said[0] > at("and the roses")[0])
        there = true; waitForIdle(); assertEquals(1, at(QueuedEdits.NOT_WHOLE).size)
    }

    @Test fun `Edit has the keyboard at the end of the words`() = runComposeUiTest {
        conversation()
        press("Edit")
        assertEquals(1, withKeyboard().size)
        onAllNodes(isFocused() and hasSetTextAction())[0].performTextInput(" at noon"); waitForIdle()
        assertEquals("water the orchard at noon", withKeyboard()[0].config[SemanticsProperties.EditableText].text)
    }

    @Test fun `a message that comes back on the page while it is open takes the keyboard from nobody`() = runComposeUiTest {
        conversation()
        press("Edit"); there = false; waitForIdle(); there = true; waitForIdle()
        assertEquals(1, onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size, "it is open still"); assertEquals(0, withKeyboard().size)
    }

    @Test fun `on a phone Edit brings no keyboard up`() = runComposeUiTest {
        conversation(keyboard = false)
        press("Edit"); assertEquals(1, onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size); assertEquals(0, withKeyboard().size)
    }
}
