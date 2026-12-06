package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.CompletableDeferred
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A queued bubble's Edit and Delete, drawn by the shared transcript row and
 * driven through the shared controller — the parts both shells use as is.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
@OptIn(ExperimentalTestApi::class)
class QueuedBubbleTest {

    private fun item(id: String, text: String, truncated: Boolean = false, editable: Boolean = true) =
        CcQueueItem(id = id, text = text, at = 1_000_000L, editable = editable, truncated = truncated)

    private val calls = mutableListOf<String>()

    /**
     * @param selectable draw the list inside a `SelectionContainer`, as both
     *   shells draw the conversation — the difference a mouse can find.
     */
    private fun ComposeUiTest.session(
        queue: CcQueue,
        answer: suspend (String) -> QueueEditResult = { QueueEditResult(ok = true, result = "deleted") },
        selectable: Boolean = false,
    ): () -> QueuedMessageController {
        var ctl: QueuedMessageController? = null
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                val c = rememberQueuedMessages(
                    key = "w1", chat = false,
                    onDelete = { id -> calls += "delete $id"; answer(id) },
                    onEdit = { id, t -> calls += "edit $id $t"; answer(id) },
                    polled = remember { mutableStateOf<CcQueue?>(queue) },
                )
                ctl = c
                val events = QueuedEdits.withQueued(emptyList(), c.queue)
                CompositionLocalProvider(LocalQueuedMessages provides c) {
                    val list: @Composable () -> Unit = {
                        Box(Modifier.width(390.dp)) {
                            Column {
                                events.forEach { TranscriptEventItem(it, onCopy = {}) }
                                QueuedEditNotes(c, onCopy = {})
                            }
                        }
                    }
                    if (selectable) SelectionContainer { list() } else list()
                }
            }
        }
        waitForIdle()
        return { ctl!! }
    }

    private fun ComposeUiTest.count(text: String) =
        onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun `an editable queued message offers Edit and Delete beside its label`() = runComposeUiTest {
        session(CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "next please"))))
        assertEquals(1, count("next please"))
        assertEquals(1, count("queued"))
        assertEquals(1, count("Edit"))
        assertEquals(1, count("Delete"))
    }

    @Test
    fun `an uncertain queue says queued and nothing else`() = runComposeUiTest {
        session(CcQueue(certain = false, items = listOf(item("aaaaaaaaaaaa", "next", editable = false))))
        assertEquals(1, count("queued"))
        assertEquals(0, count("Edit"))
        assertEquals(0, count("Delete"))
    }

    @Test
    fun `a truncated message can be deleted but not edited`() = runComposeUiTest {
        session(CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "cut", truncated = true))))
        assertEquals(0, count("Edit"))
        assertEquals(1, count("Delete"))
    }

    @Test
    fun `delete asks once, then calls by the bubble's own id`() = runComposeUiTest {
        session(CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "go"), item("bbbbbbbbbbbb", "go"))))
        onAllNodesWithText("Delete", useUnmergedTree = true)[1].performClick()
        waitForIdle()
        assertEquals(1, count(QueuedEdits.DELETE_ASK))
        assertTrue(calls.isEmpty(), "nothing is sent before the confirm")
        onAllNodesWithText("Delete", useUnmergedTree = true).fetchSemanticsNodes().size.let { assertEquals(3, it) }
        onAllNodesWithText("Delete", useUnmergedTree = true)[2].performClick()
        waitForIdle()
        assertEquals(listOf("delete bbbbbbbbbbbb"), calls)
    }

    /**
     * ⚠ THE DESKTOP CRASH (2026-12-06; every desktop since 2.14.0): Delete on a
     * queued message closed the client with "layouts are not part of the same
     * hierarchy". Both shells draw the conversation inside ONE
     * `SelectionContainer`, and the confirm dialog — a separate layout root —
     * inherited its selection registrar, so the dialog's words joined the
     * conversation's selection. A MOUSE press on them starts a selection, which
     * sorts every selectable by position: across two roots that share no
     * ancestor. A tap starts none, which is why the tests above (and the phone)
     * never met it. The rule for every overlay: OverlaysDisableSelectionTest.
     */
    @Test
    fun `under the conversation's selection a mouse deletes through the dialog`() = runComposeUiTest {
        session(CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "go"))), selectable = true)
        onNodeWithText("Delete", useUnmergedTree = true).performMouseInput { click(center) }
        waitForIdle()
        assertEquals(1, count(QueuedEdits.DELETE_ASK))
        // The dialog's words, then its verb, pressed as a pointer presses them.
        onNodeWithText(QueuedEdits.DELETE_ASK, useUnmergedTree = true).performMouseInput { click(center) }
        waitForIdle()
        assertTrue(calls.isEmpty(), "pressing the question is not the confirm")
        onAllNodesWithText("Delete", useUnmergedTree = true)[1].performMouseInput { click(center) }
        waitForIdle()
        assertEquals(listOf("delete aaaaaaaaaaaa"), calls)
    }

    /** The same dialog reached from Edit: emptied words ask before deleting. */
    @Test
    fun `under the conversation's selection a mouse confirms an emptied edit`() = runComposeUiTest {
        session(CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "first draft"))), selectable = true)
        onNodeWithText("Edit", useUnmergedTree = true).performMouseInput { click(center) }
        waitForIdle()
        onNodeWithText("first draft").performTextReplacement("")
        onNodeWithText("Save", useUnmergedTree = true).performMouseInput { click(center) }
        waitForIdle()
        assertEquals(1, count(QueuedEdits.EMPTY_ASK))
        onNodeWithText(QueuedEdits.EMPTY_ASK, useUnmergedTree = true).performMouseInput { click(center) }
        waitForIdle()
        onAllNodesWithText("Delete", useUnmergedTree = true).let { it[it.fetchSemanticsNodes().size - 1] }
            .performMouseInput { click(center) }
        waitForIdle()
        assertEquals(listOf("delete aaaaaaaaaaaa"), calls)
    }

    @Test
    fun `edit saves the new words, and emptied text asks before deleting`() = runComposeUiTest {
        session(CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "first draft"))))
        onNodeWithText("Edit", useUnmergedTree = true).performClick()
        waitForIdle()
        onNodeWithText("first draft").performTextReplacement("second draft")
        onNodeWithText("Save", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(listOf("edit aaaaaaaaaaaa second draft"), calls)
        onNodeWithText("Edit", useUnmergedTree = true).performClick()
        waitForIdle()
        onNodeWithText("first draft").performTextReplacement("")
        onNodeWithText("Save", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(1, count(QueuedEdits.EMPTY_ASK))
        assertEquals(1, calls.size, "an empty save is not sent as an edit")
    }

    @Test
    fun `while one request is out every action waits`() = runComposeUiTest {
        val gate = CompletableDeferred<QueueEditResult>()
        session(
            CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "a"), item("bbbbbbbbbbbb", "b"))),
            answer = { gate.await() },
        )
        onAllNodesWithText("Delete", useUnmergedTree = true)[0].performClick()
        waitForIdle()
        onAllNodesWithText("Delete", useUnmergedTree = true)[2].performClick()
        waitForIdle()
        // The BUTTONS (merged tree): the label inside one carries no enabled state.
        onAllNodesWithText("Edit")[1].assertIsNotEnabled()
        onAllNodesWithText("Delete")[1].assertIsNotEnabled()
        onAllNodesWithText("Delete")[0].assertIsNotEnabled()
        gate.complete(QueueEditResult(ok = false, result = "busy"))
        waitForIdle()
        assertEquals(1, count(QueuedEdits.BUSY))
    }

    @Test
    fun `already delivered drops the bubble from the answer's queue and says so`() = runComposeUiTest {
        session(
            CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "next"))),
            answer = { QueueEditResult(ok = false, result = "already_delivered", ccQueue = CcQueue(certain = true)) },
        )
        onNodeWithText("Delete", useUnmergedTree = true).performClick()
        waitForIdle()
        onAllNodesWithText("Delete", useUnmergedTree = true)[1].performClick()
        waitForIdle()
        assertEquals(0, count("next"), "the bubble is gone")
        assertEquals(1, count(QueuedEdits.ALREADY_TOOK))
    }

    @Test
    fun `an older daemon hides the actions after its first answer`() = runComposeUiTest {
        session(
            CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "next"))),
            answer = { QueueEditResult.unsupported() },
        )
        onNodeWithText("Delete", useUnmergedTree = true).performClick()
        waitForIdle()
        onAllNodesWithText("Delete", useUnmergedTree = true)[1].performClick()
        waitForIdle()
        assertEquals(0, count("Edit"))
        assertEquals(1, count(QueuedEdits.NEEDS_DAEMON))
    }

    @Test
    fun `unsent words are shown with a way to copy them`() = runComposeUiTest {
        session(
            CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "next"))),
            answer = { QueueEditResult(ok = false, result = "busy", unsent = listOf("keep me")) },
        )
        onNodeWithText("Delete", useUnmergedTree = true).performClick()
        waitForIdle()
        onAllNodesWithText("Delete", useUnmergedTree = true)[1].performClick()
        waitForIdle()
        assertEquals(1, count(QueuedEdits.UNSENT_LEAD))
        assertEquals(1, count("keep me"))
        assertEquals(1, count("Copy"))
    }

    @Test
    fun `without a host a queued chat bubble is the label alone`() = runComposeUiTest {
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                TranscriptEventItem(
                    TranscriptEvent(seq = 1, kind = "user", text = "later", queued = true, pendingId = "cccccccccccc"),
                    onCopy = {},
                )
            }
        }
        waitForIdle()
        assertEquals(1, count("queued"))
        assertEquals(0, count("Delete"))
    }

    // ---- the shells: every session and chat list provides a host and draws the notes

    private fun root(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")

    @Test
    fun `all four shell lists wire the queued host and its notes`() {
        listOf(
            "app/src/main/kotlin/com/silencelen/huginn/ui/SessionScreen.kt",
            "app/src/main/kotlin/com/silencelen/huginn/ui/ChatScreen.kt",
            "app-desktop/src/main/kotlin/com/silencelen/huginn/desktop/ui/SessionView.kt",
            "app-desktop/src/main/kotlin/com/silencelen/huginn/desktop/ui/ChatView.kt",
        ).forEach { path ->
            val f = File(root(), path)
            assertTrue(f.isFile, "$path not found")
            val text = f.readText()
            assertTrue("LocalQueuedMessages provides" in text, "$path provides no queued host")
            assertTrue("QueuedEditNotes(" in text, "$path never shows what an answer said")
        }
        listOf(
            "app/src/main/kotlin/com/silencelen/huginn/ui/SessionScreen.kt",
            "app-desktop/src/main/kotlin/com/silencelen/huginn/desktop/ui/SessionView.kt",
        ).forEach { path ->
            assertTrue("QueuedEdits.withQueued(" in File(root(), path).readText(), "$path never draws the session's queue")
        }
    }
}
