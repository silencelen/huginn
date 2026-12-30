package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.SendKeysResult
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TypingState
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred

/** A message the server held, where the server's own words are used: for an id it no longer holds that is "unknown", never "gone". */
@OptIn(ExperimentalTestApi::class)
class HeldWordsTest {
    private val book = QueuedDraftBook()
    private val field = mutableListOf<String>()
    private val now = 1_760_000_000_000L
    private fun waits(id: String, queued: Int = 1) = SendKeysResult(ok = true, queued = queued, blockedBy = "attention", sendId = id)

    private fun ComposeUiTest.conversation(answer: suspend (String) -> QueueEditResult) {
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                val c = rememberQueuedMessages("s", chat = false, onDelete = { answer(it) }, onEdit = { _, _ -> QueueEditResult(ok = true, result = "edited") },
                    polled = mutableStateOf<CcQueue?>(null), book = book, onTakeBack = { _, words -> field += words })
                CompositionLocalProvider(LocalQueuedMessages provides c) {
                    Box(Modifier.width(390.dp)) { Column {
                        QueuedEdits.withQueued(emptyList(), c.queue).forEach { ev -> key(ev.seq) { TranscriptEventItem(ev, onCopy = {}) } }
                        QueuedEditNotes(c, onCopy = {})
                    } }
                }
            }
        }
        waitForIdle()
    }
    private fun ComposeUiTest.times(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun `taken out though its answer was lost, the words are somewhere`() = runComposeUiTest {
        book.sent("s", "water the orchard", waits("aaaaaaaaaaaa"), now)
        var n = 0
        conversation { if (++n == 1) throw IOException("reset") else QueueEditResult(ok = false, result = "unknown", error = "that message is not in Claude Code's queue") }
        onNodeWithText("Take back", useUnmergedTree = true).performClick()
        mainClock.advanceTimeBy(5_000)
        waitForIdle()
        book.holds("s", TypingState(queued = 0))
        waitForIdle()
        assertEquals(1, field.size + times("water the orchard"), "the server has let it go, and nobody has the words: field $field")
    }

    @Test
    fun `mine that was delivered does not wait because somebody else's does`() {
        book.sent("s", "water the orchard", waits("aaaaaaaaaaaa"), now)
        book.holds("s", TypingState(queued = 2), now + 1_000)       // another device has sent one after it
        book.holds("s", TypingState(queued = 1), now + 2_000)       // mine went first
        assertEquals(emptyList(), book.waiting("s"), "it is Claude's by now, and is shown as one that waits")
    }

    @Test
    fun `one that another device took out was not refused`() {
        book.sent("s", "first", waits("aaaaaaaaaaaa"), now)
        book.holds("s", TypingState(queued = 0, lastError = "the session was busy"), now + 1_000)
        assertEquals(listOf("first"), book.of("s", chat = false).failed)
        book.sent("s", "second", waits("bbbbbbbbbbbb"), now + 2_000)
        book.holds("s", TypingState(queued = 1, lastError = "the session was busy"), now + 3_000)
        book.holds("s", TypingState(queued = 0, lastError = "the session was busy"), now + 4_000)
        assertEquals(listOf("first"), book.of("s", chat = false).failed, "an old error was put down to it")
    }
}
