package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.HeldMessage
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.SendKeysResult
import com.silencelen.huginn.data.TypingState
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** The messages a newer server holds, which it lists one by one: whoever sent them, and each by its own id. */
@OptIn(ExperimentalTestApi::class)
class HeldByIdTest {
    private val book = QueuedDraftBook()
    private val field = mutableListOf<String>()
    private val asked = mutableListOf<String>()
    private val changes = mutableListOf<List<String>>()
    /** This device's clock; the server's is five minutes ahead. */
    private val now = 1_760_000_000_000L
    private val there = now + 300_000
    private val a = "aaaaaaaaaaaa"
    private val b = "bbbbbbbbbbbb"
    private val c = "cccccccccccc"

    private fun one(id: String, text: String, at: Long = there, more: HeldMessage.() -> HeldMessage = { this }) =
        HeldMessage(id = id, text = text, textLength = text.length, sentAt = at, canChange = true).more()
    private fun state(vararg held: HeldMessage, more: Int = 0) = TypingState(queued = held.count { !it.unsure }, blockedBy = "attention", held = held.toList(), heldMore = more)
    private fun mine(id: String, text: String, n: Int, at: Long = now) = book.sent("s", text, SendKeysResult(ok = true, queued = n, blockedBy = "attention", sendId = id), at)

    private fun ComposeUiTest.conversation(change: (String, String, String) -> QueueEditResult = { _, _, _ -> QueueEditResult(ok = true, result = "edited") }, answer: suspend (String) -> QueueEditResult = { QueueEditResult(ok = true, result = "deleted") }) {
        val queue = mutableStateOf<CcQueue?>(null)
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                val on = rememberQueuedMessages("s", chat = false, onDelete = { asked += it; answer(it) }, onEdit = { _, _ -> error("without what it said before") },
                    polled = queue, book = book, onTakeBack = { _, words -> field += words }, onChange = { id, text, was -> changes += listOf(id, text, was); change(id, text, was) })
                CompositionLocalProvider(LocalQueuedMessages provides on) {
                    Box(Modifier.width(390.dp)) {
                        Column {
                            QueuedEdits.withQueued(emptyList(), on.queue).forEach { ev -> key(ev.seq) { TranscriptEventItem(ev, onCopy = {}) } }
                            QueuedEditNotes(on, onCopy = {})
                        }
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.times(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun ComposeUiTest.press(words: String, n: Int = 0) { onAllNodesWithText(words, useUnmergedTree = true)[n].performClick(); waitForIdle() }
    private fun ComposeUiTest.says(state: TypingState, at: Long = now + 2_000) { book.holds("s", state, at); waitForIdle() }

    @Test fun `all of them are seen whoever sent them`() = runComposeUiTest {
        conversation()
        says(state(one(a, "water the orchard"), one(b, "and the roses"), one(c, "from the phone"), more = 2))
        assertEquals(listOf(1, 1, 1, 3), listOf("water the orchard", "and the roses", "from the phone", "Take back").map { times(it) })
        assertEquals(1, times("2 more messages wait"))
    }

    @Test fun `one behind mine that another device takes out leaves mine there`() = runComposeUiTest {
        mine(a, "water the orchard", 1)
        conversation()
        says(state(one(a, "water the orchard"), one(b, "from the phone")))
        says(state(one(a, "water the orchard")), now + 4_000)
        assertEquals(listOf(1, 0), listOf("water the orchard", "from the phone").map { times(it) })
        // And once it has gone it is gone, though the server's clock is ahead of ours.
        says(state(), now + 6_000)
        assertEquals(0, times("water the orchard"))
    }

    @Test fun `an answer from before a send takes nothing away`() = runComposeUiTest {
        conversation()
        mine(b, "the second", 2, at = now + 3_000)
        says(state(one(a, "the first")), now + 2_500)
        assertEquals(listOf(1, 1), listOf("the first", "the second").map { times(it) })
        says(state(one(a, "the first")), now + 5_000)
        assertEquals(listOf(1, 0), listOf("the first", "the second").map { times(it) })
    }

    @Test fun `it comes back with all of its text once and is gone on the other device`() = runComposeUiTest {
        val long = "water the orchard " + "and the roses ".repeat(400)
        val out = mutableSetOf<String>()
        conversation { id -> if (out.add(id)) QueueEditResult(ok = true, result = "deleted", text = long) else QueueEditResult(ok = false, result = "unknown", reason = "taken-back", error = "e") }
        says(state(one(a, long.take(4_000)) { copy(textCut = true, textLength = long.length) }, one(b, "stays")))
        press("Take back")
        assertEquals(listOf(long), field)
        assertEquals(listOf(0, 1), listOf("water the orchard", "stays").map { times(it) })
        // The other device had not heard of it yet.
        says(state(one(a, long.take(4_000)) { copy(textCut = true) }, one(b, "stays")), now + 3_000)
        press("Take back")
        assertEquals(1, field.size, "it is there twice")
        assertEquals(1, times(QueuedEdits.TAKEN_BACK))
        assertEquals(0, times("water the orchard"))
    }

    @Test fun `one that another device has changed meanwhile`() = runComposeUiTest {
        var said = "water the orchard"
        conversation(change = { _, text, was -> if (was != said) QueueEditResult(ok = false, result = "changed", text = said) else { said = text; QueueEditResult(ok = true, result = "edited") } })
        says(state(one(a, said)))
        said = "water the roses"
        press("Edit")
        onNodeWithText("water the orchard", useUnmergedTree = true).let { onNode(hasSetTextAction()).performTextReplacement("water everything") }
        press("Save")
        assertEquals("water the roses", said)
        assertEquals(1, times(QueuedEdits.CHANGED))
        assertEquals(1, times("water everything"), "what was typed is lost")
        press("Save")
        assertEquals("water everything", said)
        assertEquals(listOf("water the orchard", "water the roses"), changes.map { it[2] })
    }

    @Test fun `one the server is not sure of says so and can only be taken back`() = runComposeUiTest {
        conversation { QueueEditResult(ok = true, result = "deleted", text = "water the orchard") }
        says(state(one(a, "water the orchard") { copy(unsure = true, canChange = false) }))
        assertEquals(listOf(1, 1, 0), listOf(QueuedEdits.UNSURE, "Take back", "Edit").map { times(it) })
        press("Take back")
        assertEquals(listOf("water the orchard"), field)
        assertEquals(0, times(QueuedEdits.UNSURE))
        assertEquals(false, book.waits("s"))
    }

    @Test fun `what the server says of such a one stands there and from the session's box it cannot be taken`() = runComposeUiTest {
        conversation()
        val why = "Another conversation is open there now. It is not sent by itself."
        says(state(one(a, "water the orchard") { copy(unsure = true, canChange = false, why = why) }, one(b, "and the roses") { copy(unsure = true, canChange = false, why = "It stands in the message box.", inBox = true) }))
        assertEquals(listOf(1, 1, 0, 1, 1), listOf(why, "It stands in the message box.", QueuedEdits.UNSURE, "and the roses", "Take back").map { times(it) })
    }

    @Test fun `with large letters or in a narrow pane its buttons are words in one piece`() {
        for ((font, wide) in listOf(1f to 305, 1f to 240, 2f to 390)) runSkikoComposeUiTest(Size(wide * 2.625f, 2400f), Density(2.625f, font)) {
            conversation()
            says(state(one(a, "water the orchard")))
            val (edit, delete) = listOf("Edit", "Delete").map { onAllNodesWithText(it, useUnmergedTree = true)[0].fetchSemanticsNode().size }
            assertEquals(edit.height, delete.height, "font $font in $wide dp: $delete")
        }
    }

    @Test fun `one on its way offers nothing`() = runComposeUiTest {
        conversation()
        says(state(one(a, "water the orchard") { copy(typing = true, canChange = false) }))
        assertEquals(listOf(1, 0), listOf("water the orchard", "Take back").map { times(it) })
    }
}
