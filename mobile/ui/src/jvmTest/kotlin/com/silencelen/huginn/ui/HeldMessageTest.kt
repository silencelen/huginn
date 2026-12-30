package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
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
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals

/** A message the server holds while a question waits: it stands in the conversation, and comes back into the text field, once and never twice. */
@OptIn(ExperimentalTestApi::class)
class HeldMessageTest {
    private val book = QueuedDraftBook()
    private val field = mutableListOf<String>()
    private var into = ""
    private val asked = mutableListOf<String>()
    private val now = 1_760_000_000_000L
    private val waits = SendKeysResult(ok = true, queued = 1, blockedBy = "attention", sendId = "aaaaaaaaaaaa")

    private fun ComposeUiTest.conversation(
        name: String = "s", events: MutableState<List<TranscriptEvent>> = mutableStateOf(emptyList()), queue: MutableState<CcQueue?> = mutableStateOf(null),
        open: MutableState<Boolean> = mutableStateOf(true), answer: suspend (String) -> QueueEditResult,
    ) {
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                if (open.value) {
                    val c = rememberQueuedMessages(name, chat = false, onDelete = { asked += it; answer(it) }, onEdit = { _, _ -> QueueEditResult(ok = true, result = "edited") },
                        polled = queue, book = book, onTakeBack = { session, words -> into = session; field += words })
                    CompositionLocalProvider(LocalQueuedMessages provides c) {
                        Box(Modifier.width(390.dp)) {
                            Column {
                                QueuedEdits.withQueued(events.value, c.queue).forEach { ev -> key(ev.seq) { TranscriptEventItem(ev, onCopy = {}) } }
                                QueuedEditNotes(c, onCopy = {})
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()
    }

    /** What the server says of one it holds no longer, word for word. */
    private val notThere = QueueEditResult(ok = false, result = "unknown", error = "that message is not in Claude Code's queue")

    private fun ComposeUiTest.times(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun ComposeUiTest.takeBack() { onNodeWithText("Take back", useUnmergedTree = true).performClick(); waitForIdle() }

    @Test
    fun `a held message is shown and comes back into the field`() = runComposeUiTest {
        book.sent("s", "water the orchard", waits, now)
        conversation { QueueEditResult(ok = true, result = "deleted") }
        assertEquals(1, times("water the orchard"), "it has gone from the screen")
        takeBack()
        assertEquals(listOf("water the orchard"), field)
        assertEquals(0, times("water the orchard"))
        assertEquals(listOf("aaaaaaaaaaaa"), asked)
    }

    @Test
    fun `one that was delivered in that moment stays Claude's`() = runComposeUiTest {
        book.sent("s", "water the orchard", waits, now)
        conversation { QueueEditResult(ok = false, result = "already_delivered") }
        takeBack()
        assertEquals(emptyList(), field, "it is there twice")
        assertEquals(1, times(QueuedEdits.ALREADY_TOOK))
    }

    @Test
    fun `an answer that got lost is asked for again`() = runComposeUiTest {
        book.sent("s", "water the orchard", waits, now)
        var n = 0
        conversation { if (++n == 1) throw IOException("reset") else notThere }
        takeBack()
        mainClock.advanceTimeBy(5_000)
        waitForIdle()
        assertEquals(listOf("water the orchard"), field, "it was taken out, and is nowhere")
    }

    @Test
    fun `with no answer at all it stays where it is, whatever the queue says then`() = runComposeUiTest {
        book.sent("s", "water the orchard", waits, now)
        var away = true
        conversation { if (away) throw IOException("away") else notThere }
        takeBack()
        mainClock.advanceTimeBy(10_000)
        waitForIdle()
        book.holds("s", TypingState(queued = 0))
        waitForIdle()
        assertEquals(1, times("water the orchard"))
        assertEquals(emptyList(), field)
        away = false
        takeBack()
        assertEquals(listOf("water the orchard"), field)
    }

    @Test
    fun `it comes back though somebody has gone to another conversation`() = runComposeUiTest {
        book.sent("s", "water the orchard", waits, now)
        val answer = CompletableDeferred<QueueEditResult>()
        val open = mutableStateOf(true)
        conversation(open = open) { answer.await() }
        takeBack()
        open.value = false
        waitForIdle()
        answer.complete(QueueEditResult(ok = true, result = "deleted"))
        waitForIdle()
        assertEquals(listOf("water the orchard"), field)
    }

    @Test
    fun `once delivered it stands there once`() = runComposeUiTest {
        book.sent("s", "water the orchard", waits, now)
        val events = mutableStateOf(emptyList<TranscriptEvent>())
        val queue = mutableStateOf<CcQueue?>(null)
        conversation(events = events, queue = queue) { error("not asked") }
        queue.value = CcQueue(certain = true, items = listOf(CcQueueItem("bbbbbbbbbbbb", "water the orchard", now + 900, editable = true)))
        waitForIdle()
        assertEquals(1, times("water the orchard"), "in both queues for a moment")
        queue.value = null
        events.value = listOf(TranscriptEvent(seq = 1, kind = "user", ts = now / 1000 + 1, text = "water the orchard"))
        waitForIdle()
        assertEquals(1, times("water the orchard"), "in the queue and in the transcript")
        book.holds("s", TypingState(queued = 0))
        waitForIdle()
        assertEquals(1, times("water the orchard"))
        assertEquals(0, times("Take back"))
    }

    @Test
    fun `it goes along with its session's name and is told when that is over`() = runComposeUiTest {
        book.follow(mapOf("s" to 1L))
        book.sent("s", "water the orchard", waits, now)
        book.sent("s", "then sleep", waits.copy(queued = 2, sendId = "cccccccccccc"), now)
        book.holds("s", TypingState(queued = 1))
        book.follow(mapOf("t" to 1L))
        conversation(name = "t") { QueueEditResult(ok = true, result = "deleted") }
        assertEquals(0 to 1, times("water the orchard") to times("then sleep"), "the first one goes first")
        book.follow(mapOf("t" to 2L))
        waitForIdle()
        assertEquals(1, times(QueuedEdits.LOST_LEAD))
        assertEquals(1, times("then sleep"))
        assertEquals(0, times("Take back"))
    }

    @Test
    fun `what landed or was sent before is not held`() = runComposeUiTest {
        book.sent("s", "a", waits.copy(queued = 0, delivered = true), now)
        book.sent("s", "b", waits.copy(sendId = null), now)
        book.sent("s", "c", waits, now)
        book.sent("s", "c", waits.copy(duplicate = true), now)
        conversation { error("not asked") }
        assertEquals(1, times("Take back"))
    }

    @Test
    fun `an answer older than the last send takes nothing away`() {
        book.sent("s", "a", waits, now)
        book.sent("s", "b", waits.copy(queued = 2, sendId = "cccccccccccc"), now + 900)
        book.holds("s", TypingState(queued = 1), asked = now + 500)
        assertEquals(listOf("a", "b"), book.waiting("s"), "that one was counted before b was sent")
        book.holds("s", TypingState(queued = 1), asked = now + 2_000)
        assertEquals(listOf("b"), book.waiting("s"))
    }

    @Test
    fun `one that is being delivered is still there until that is over`() {
        book.sent("s", "a", waits, now)
        book.holds("s", TypingState(queued = 0, delivering = true))
        assertEquals(true to listOf("a"), book.waits("s") to book.waiting("s"), "it can come back into the queue")
        book.holds("s", TypingState(queued = 0))
        assertEquals(false to emptyList(), book.waits("s") to book.waiting("s"))
    }

    @Test
    fun `the words of one that could not be sent are told`() = runComposeUiTest {
        book.sent("s", "water the orchard", waits, now)
        conversation { error("not asked") }
        book.holds("s", TypingState(queued = 0, lastError = "the pane is gone"))
        waitForIdle()
        assertEquals(1, times(QueuedEdits.FAILED_LEAD))
        assertEquals(1, times("water the orchard"))
        assertEquals(0, times("Take back"))
    }

    @Test
    fun `it comes back to its session though that has another name by then`() = runComposeUiTest {
        book.follow(mapOf("s" to 1L))
        book.sent("s", "water the orchard", waits, now)
        val answer = CompletableDeferred<QueueEditResult>()
        conversation { answer.await() }
        takeBack()
        book.follow(mapOf("t" to 1L))
        answer.complete(QueueEditResult(ok = true, result = "deleted"))
        waitForIdle()
        assertEquals("t" to listOf("water the orchard"), into to field)
    }
}
