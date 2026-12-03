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
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * One queued message is ONE bubble in the conversation, with its Edit and Delete
 * (reported 12-02: two bubbles, footed `queued` and `queued · Edit · Delete`).
 * Drawn through the shared row and controller, wired the way the session shells
 * wire them, over transcript events shaped as the daemon sends them: a message
 * waiting in Claude Code's queue is ALSO in the transcript, as a `user` event
 * marked queued with no pendingId.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
@OptIn(ExperimentalTestApi::class)
class QueuedOnceTest {

    private val calls = mutableListOf<String>()

    private fun copy(seq: Int, text: String, ts: Long?, queued: Boolean = true) =
        TranscriptEvent(seq = seq, kind = "user", text = text, ts = ts, queued = queued)

    private fun item(id: String, text: String, at: Long?, system: Boolean = false) =
        CcQueueItem(id = id, text = text, at = at, system = system, editable = !system)

    private val base = listOf(copy(1, "hello", 1_796_205_500L, queued = false), TranscriptEvent(seq = 2, kind = "assistant", text = "working on it"))
    private val msg = "also fix the header"
    private val msgCopy = copy(3, msg, 1_796_205_605L)
    private val msgItem = item("07ca884b4d05", msg, 1_796_205_605_450L)

    private class Conversation(
        val events: MutableState<List<TranscriptEvent>>,
        val queue: MutableState<CcQueue?>,
        val open: MutableState<Boolean>,
    )

    private fun ComposeUiTest.conversation(
        events: List<TranscriptEvent>,
        queue: CcQueue?,
        name: String,
        chat: Boolean = false,
        answer: suspend (String, String?) -> QueueEditResult = { _, _ -> QueueEditResult(ok = true, result = "deleted") },
    ): Conversation {
        val conv = Conversation(mutableStateOf(events), mutableStateOf(queue), mutableStateOf(true))
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                // `open` false is the conversation left (another tab, another
                // screen): the controller goes with it, as it does in the shells.
                if (conv.open.value) {
                    val c = rememberQueuedMessages(
                        key = name, chat = chat,
                        onDelete = { id -> calls += "delete $id"; answer(id, null) },
                        onEdit = { id, t -> calls += "edit $id $t"; answer(id, t) },
                    )
                    c.polled = conv.queue.value
                    // A chat's transcript carries its own pending bubbles; a
                    // session's queue is laid over its transcript, as in
                    // SessionScreen and SessionView.
                    val drawn = if (chat) conv.events.value else QueuedEdits.withQueued(conv.events.value, c.queue)
                    CompositionLocalProvider(LocalQueuedMessages provides c) {
                        Box(Modifier.width(390.dp)) {
                            Column {
                                // Keyed by seq, as the shells' lists are (TranscriptGroups.keys).
                                drawn.forEach { ev -> key(ev.seq) { TranscriptEventItem(ev, onCopy = {}) } }
                                QueuedEditNotes(c, onCopy = {})
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()
        return conv
    }

    private fun ComposeUiTest.count(text: String) =
        onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().size

    /** Delete on the [n]th bubble that offers it, then the dialog's own Delete. */
    private fun ComposeUiTest.deleteNth(n: Int = 0) {
        onAllNodesWithText("Delete", useUnmergedTree = true)[n].performClick()
        waitForIdle()
        val all = onAllNodesWithText("Delete", useUnmergedTree = true)
        all[all.fetchSemanticsNodes().size - 1].performClick()
        waitForIdle()
    }

    // ------------------------------------------------------------ Q1 the owner's case

    @Test
    fun `a session working with one message queued shows one bubble - queued, Edit, Delete`() = runComposeUiTest {
        conversation(base + msgCopy, CcQueue(certain = true, items = listOf(msgItem)), "q1")
        assertEquals(1, count(msg), "the queued message is drawn ${count(msg)} times")
        assertEquals(1, count("queued"))
        assertEquals(1, count("Edit"))
        assertEquals(1, count("Delete"))
    }

    @Test
    fun `the real transcript's two waiting messages are two bubbles, each with its actions`() = runComposeUiTest {
        val events = listOf(
            copy(1, "queued two: say banana", 1_795_920_002L, queued = false),
            copy(2, "queued three: say cherry", 1_795_920_017L),
            copy(3, "queued four: say date", 1_795_920_019L),
        )
        val q = CcQueue(
            certain = true,
            items = listOf(
                item("f3fddfb3ba9f", "queued three: say cherry", 1_795_920_017_802L),
                item("a14acffce139", "queued four: say date", 1_795_920_019_233L),
                item("efcba5778b52", "<task-notification>\n<summary>done</summary>\n</task-notification>", 1_795_920_021_726L, system = true),
            ),
        )
        conversation(events, q, "q1b")
        assertEquals(1, count("queued three: say cherry"))
        assertEquals(1, count("queued four: say date"))
        assertEquals(2, count("queued"))
        assertEquals(2, count("Edit"))
        assertEquals(2, count("Delete"))
    }

    // ------------------------------------------------------- Q2 the same words twice

    @Test
    fun `the same words sent twice are two bubbles, and editing one edits only it`() = runComposeUiTest {
        val events = base + copy(3, "go", 1_000L) + copy(4, "go", 1_003L)
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "go", 1_000_400L), item("bbbbbbbbbbbb", "go", 1_003_100L)))
        conversation(events, q, "q2")
        assertEquals(2, count("go"))
        assertEquals(2, count("Edit"))
        onAllNodesWithText("Edit", useUnmergedTree = true)[1].performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextReplacement("go now")
        onNodeWithText("Save", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(listOf("edit bbbbbbbbbbbb go now"), calls)
    }

    // --------------------------------------------------------------- Q3 delivered

    @Test
    fun `a delivered message is one sent bubble with no actions while the queue catches up`() = runComposeUiTest {
        conversation(base + msgCopy.copy(queued = false), CcQueue(certain = true, items = listOf(msgItem)), "q3")
        assertEquals(1, count(msg))
        assertEquals(0, count("queued"))
        assertEquals(0, count("Edit"))
        assertEquals(0, count("Delete"))
    }

    @Test
    fun `taken by Claude before the transcript says so - one bubble, label only, in place`() = runComposeUiTest {
        val conv = conversation(base + msgCopy, CcQueue(certain = true, items = listOf(msgItem)), "q3b")
        conv.queue.value = CcQueue(certain = true, items = emptyList())
        waitForIdle()
        assertEquals(1, count(msg))
        assertEquals(1, count("queued"))
        assertEquals(0, count("Edit"))
        conv.events.value = base + msgCopy.copy(queued = false)
        waitForIdle()
        assertEquals(1, count(msg))
        assertEquals(0, count("queued"))
    }

    @Test
    fun `Claude taking the message as Delete is pressed - the bubble stays, then turns sent`() = runComposeUiTest {
        val conv = conversation(
            base + msgCopy, CcQueue(certain = true, items = listOf(msgItem)), "q3c",
            answer = { _, _ -> QueueEditResult(ok = false, result = "already_delivered", ccQueue = CcQueue(certain = true)) },
        )
        deleteNth(0)
        assertEquals(1, count(msg), "the message blinked out before the transcript said it was delivered")
        assertEquals(1, count(QueuedEdits.ALREADY_TOOK))
        assertEquals(0, count("Edit"))
        conv.events.value = base + msgCopy.copy(queued = false)
        waitForIdle()
        assertEquals(1, count(msg))
        assertEquals(0, count("queued"))
    }

    // ---------------------------------------------------------- Q4 Delete and Edit

    @Test
    fun `an edit already open survives the transcript catching up`() = runComposeUiTest {
        // The queue is usually read before the transcript: the bubble is the
        // item's own, then the transcript's copy of the same message lands.
        val conv = conversation(base, CcQueue(certain = true, items = listOf(msgItem)), "q4e")
        onNodeWithText("Edit", useUnmergedTree = true).performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextReplacement("also fix the header, and the logo")
        conv.events.value = base + msgCopy
        waitForIdle()
        onNode(hasSetTextAction()).assertTextEquals("also fix the header, and the logo")
        assertEquals(0, count(msg), "the transcript's copy drew a second bubble")
    }

    @Test
    fun `a chat's queued message is one bubble whose actions use its pending id`() = runComposeUiTest {
        val pending = TranscriptEvent(seq = 3, kind = "user", text = "later", queued = true, pendingId = "cccccccccccc")
        conversation(base + pending, null, "q4f", chat = true)
        assertEquals(1, count("later"))
        assertEquals(1, count("Edit"))
        deleteNth(0)
        assertEquals(listOf("delete cccccccccccc"), calls)
    }

    // ------------------------------------------------------------- Q5 unchanged

    @Test
    fun `an older daemon with no queue on the wire shows the transcript's label alone`() = runComposeUiTest {
        conversation(base + msgCopy, null, "q5")
        assertEquals(1, count(msg))
        assertEquals(1, count("queued"))
        assertEquals(0, count("Edit"))
        assertEquals(0, count("Delete"))
    }
}
