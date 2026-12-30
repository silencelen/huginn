package com.silencelen.huginn

import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.QueuedEdits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Queued messages shown as bubbles and edited or deleted from them: which
 * items become bubbles, which bubbles get which actions, and what one answer
 * from the daemon leaves on screen. The attack list of the queue lane, pure.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class QueuedEditsTest {

    private fun item(
        id: String, text: String, at: Long? = 1_000_000L, system: Boolean = false,
        editable: Boolean = true, truncated: Boolean = false,
    ) = CcQueueItem(id = id, text = text, at = at, system = system, editable = editable, truncated = truncated)

    private fun user(seq: Int, text: String, ts: Long? = null, queued: Boolean = false, pendingId: String? = null) =
        TranscriptEvent(seq = seq, kind = "user", text = text, ts = ts, queued = queued, pendingId = pendingId)

    private val base = listOf(user(1, "hello", ts = 900L), TranscriptEvent(seq = 2, kind = "assistant", text = "hi"))
    private val none = QueuedEdits.State()

    @Test
    fun `system items are never person bubbles and never get actions`() {
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "task done", system = true, editable = false)))
        val shown = QueuedEdits.withQueued(base, q)
        assertEquals(base, shown, "nothing appended")
        assertEquals(QueuedEdits.Actions.NONE, QueuedEdits.sessionActions("aaaaaaaaaaaa", q, none))
    }

    @Test
    fun `queued items come after the last event, labelled queued, bound to their id`() {
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "next please")))
        val shown = QueuedEdits.withQueued(base, q)
        assertEquals(3, shown.size)
        val b = shown.last()
        assertEquals("user", b.kind)
        assertTrue(b.queued)
        assertEquals("next please", b.text)
        assertEquals("aaaaaaaaaaaa", b.pendingId)
        assertTrue(b.seq < 0, "a synthetic seq never collides with the transcript's")
        val a = QueuedEdits.sessionActions("aaaaaaaaaaaa", q, none)
        assertTrue(a.edit && a.delete && a.enabled)
    }

    @Test
    fun `an uncertain queue is a label only, no actions`() {
        val q = CcQueue(certain = false, items = listOf(item("aaaaaaaaaaaa", "next", editable = false)))
        assertEquals(3, QueuedEdits.withQueued(base, q).size, "still shown as queued")
        assertFalse(QueuedEdits.sessionActions("aaaaaaaaaaaa", q, none).any)
        // Even an item the wire marks editable is not, under an uncertain queue.
        val odd = CcQueue(certain = false, items = listOf(item("aaaaaaaaaaaa", "next", editable = true)))
        assertFalse(QueuedEdits.sessionActions("aaaaaaaaaaaa", odd, none).any)
    }

    @Test
    fun `a message the transcript already shows is not drawn twice`() {
        // Claude took it (transcript, ts in SECONDS) while the queue record lags (at in ms).
        val events = base + user(3, "next please", ts = 1_001L)
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "next please", at = 1_000_500L)))
        val shown = QueuedEdits.withQueued(events, q)
        assertEquals(events, shown)
    }

    @Test
    fun `an older identical message does not hide a new queued one`() {
        val events = base + user(3, "continue", ts = 100L)
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "continue", at = 1_000_000L)))
        assertEquals(events.size + 1, QueuedEdits.withQueued(events, q).size)
    }

    @Test
    fun `two identical queued texts are two bubbles with their own ids`() {
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "go"), item("bbbbbbbbbbbb", "go")))
        val added = QueuedEdits.withQueued(base, q).drop(base.size)
        assertEquals(listOf("aaaaaaaaaaaa", "bbbbbbbbbbbb"), added.map { it.pendingId })
        assertEquals(2, added.map { it.seq }.toSet().size)
        // One delivered copy in the transcript takes ONE of them, not both.
        val one = QueuedEdits.withQueued(base + user(3, "go", ts = 1_001L), q).drop(base.size + 1)
        assertEquals(listOf("bbbbbbbbbbbb"), one.map { it.pendingId })
    }

    @Test
    fun `a truncated item offers delete but not edit`() {
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "long…", truncated = true)))
        val a = QueuedEdits.sessionActions("aaaaaaaaaaaa", q, none)
        assertFalse(a.edit)
        assertTrue(a.delete)
    }

    @Test
    fun `a second action waits for the first answer on the same target`() {
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "a"), item("bbbbbbbbbbbb", "b")))
        val busy = assertNotNull(none.begin("aaaaaaaaaaaa"))
        assertNull(busy.begin("bbbbbbbbbbbb"), "the second is refused while the first is out")
        assertFalse(QueuedEdits.sessionActions("bbbbbbbbbbbb", q, busy).enabled)
        assertFalse(QueuedEdits.sessionActions("aaaaaaaaaaaa", q, busy).enabled)
        val done = busy.finish("aaaaaaaaaaaa", QueueEditResult(ok = true, result = "edited", ccQueue = q), "a", polled = null)
        assertNull(done.inFlight)
        assertTrue(QueuedEdits.sessionActions("bbbbbbbbbbbb", q, done).enabled)
    }

    @Test
    fun `already delivered drops the bubble at once and says so plainly`() {
        val polled = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "next")))
        val fresh = CcQueue(certain = true, items = emptyList())
        val st = none.begin("aaaaaaaaaaaa")!!
            .finish("aaaaaaaaaaaa", QueueEditResult(ok = false, result = "already_delivered", ccQueue = fresh), "next", polled)
        assertSame(fresh, st.queue(polled), "the answer's queue wins over the poll it was sent against")
        assertEquals(base, QueuedEdits.withQueued(base, st.queue(polled)), "bubble gone")
        assertEquals(QueuedEdits.ALREADY_TOOK, st.note?.text)
        assertNull(st.inFlight)
        // A newer poll replaces the answer's queue; the note stays until dismissed, once.
        val newer = CcQueue(certain = true, items = emptyList())
        assertSame(newer, st.queue(newer))
        assertEquals(st, st.copy(), "nothing in the state re-fires")
        assertNull(st.dismiss().note)
    }

    @Test
    fun `an older daemon hides the actions for that server`() {
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "a")))
        val st = none.begin("aaaaaaaaaaaa")!!
            .finish("aaaaaaaaaaaa", QueueEditResult.unsupported(), "a", polled = q)
        assertFalse(st.supported)
        assertFalse(QueuedEdits.sessionActions("aaaaaaaaaaaa", q, st).any)
        assertNull(st.begin("aaaaaaaaaaaa"))
        assertEquals(QueuedEdits.NEEDS_DAEMON, st.note?.text)
        // The chat side reads the same state.
        assertFalse(QueuedEdits.chatActions(user(5, "x", queued = true, pendingId = "cccccccccccc"), st).any)
    }

    @Test
    fun `each result reads as one plain line, never a claimed success`() {
        fun note(result: String, text: String = "x") = QueuedEdits.noteFor(QueueEditResult(result = result), text)
        assertNull(note("deleted"))
        assertNull(note("edited"))
        assertEquals(QueuedEdits.MAY_HAVE_GONE, QueuedEdits.noteFor(QueueEditResult(ok = true, result = "deleted", unsure = true), "x"))
        assertEquals(QueuedEdits.NOT_WHOLE, note(QueueEditResult.NOT_WHOLE))
        assertEquals(QueuedEdits.ALREADY_TOOK, note("already_delivered"))
        assertEquals(QueuedEdits.BUSY, note("busy"))
        assertEquals(QueuedEdits.UNKNOWN, note("unknown"))
        assertEquals(QueuedEdits.BANG, note("not_editable", "!ls"))
        assertEquals(QueuedEdits.NOT_EDITABLE, note("not_editable", "plain"))
        // Something this client does not know: never silence, never success.
        val odd = assertNotNull(note("teleported"))
        assertFalse(odd.contains("deleted", ignoreCase = true) || odd.contains("edited", ignoreCase = true))
        assertTrue(QueuedEdits.ALREADY_TOOK == "Claude already took this message")
        assertTrue(QueuedEdits.BUSY == "Couldn't edit right now — try again")
        assertTrue(QueuedEdits.UNKNOWN == "Couldn't tell what's queued; nothing was changed")
    }

    @Test
    fun `a retype that stopped part-way keeps the words it could not put back`() {
        val st = none.begin("aaaaaaaaaaaa")!!.finish(
            "aaaaaaaaaaaa",
            QueueEditResult(ok = false, result = "busy", unsent = listOf("one", "two")), "a", polled = null,
        )
        assertEquals(listOf("one", "two"), st.unsent)
        assertTrue(st.dismiss().unsent.isEmpty())
    }

    @Test
    fun `a failed request frees the actions and does not claim anything happened`() {
        val st = none.begin("aaaaaaaaaaaa")!!.failed("aaaaaaaaaaaa", "timeout")
        assertNull(st.inFlight)
        assertTrue(st.supported)
        val n = assertNotNull(st.note).text
        assertTrue(n.contains("timeout"))
        assertFalse(n.contains("deleted") || n.contains("edited"))
    }

    @Test
    fun `chat pending bubbles act by pending id, and only with one`() {
        val pending = user(7, "later", queued = true, pendingId = "cccccccccccc")
        val a = QueuedEdits.chatActions(pending, none)
        assertTrue(a.edit && a.delete && a.enabled)
        assertFalse(QueuedEdits.chatActions(user(7, "later", queued = true), none).any, "an older daemon gave no id")
        assertFalse(QueuedEdits.chatActions(user(8, "sent"), none).any, "a delivered message is not queued")
        val st = none.begin("cccccccccccc")!!.finish(
            "cccccccccccc", QueueEditResult(ok = false, result = "already_delivered"), "later", polled = null,
        )
        assertEquals(QueuedEdits.ALREADY_TOOK, st.note?.text)
        assertEquals("cccccccccccc", st.note?.id)
    }

    // ------------------------------------------- following the tail (A3d)

    private fun mark(vararg items: CcQueueItem) =
        QueuedEdits.followMark(QueuedEdits.withQueued(base, CcQueue(certain = true, items = items.toList())))

    @Test
    fun `a queued bubble appearing changes the follow mark`() {
        assertTrue(mark() != mark(item("aaaaaaaaaaaa", "one")), "the list must follow it")
    }

    @Test
    fun `a swap that keeps the count still changes the follow mark`() {
        // One bubble delivered, another queued: same number of rows, different tail.
        assertTrue(mark(item("aaaaaaaaaaaa", "one")) != mark(item("bbbbbbbbbbbb", "one")))
    }

    @Test
    fun `an edit that lengthens the last queued bubble changes the follow mark`() {
        assertTrue(mark(item("aaaaaaaaaaaa", "one")) != mark(item("aaaaaaaaaaaa", "one, and a good deal more")))
    }

    @Test
    fun `deleting a queued bubble changes the follow mark`() {
        assertTrue(mark(item("aaaaaaaaaaaa", "one"), item("bbbbbbbbbbbb", "two")) != mark(item("aaaaaaaaaaaa", "one")))
    }

    @Test
    fun `no queue and an unchanged queue give equal marks`() {
        assertEquals(mark(), QueuedEdits.followMark(base))
        assertEquals(mark(item("aaaaaaaaaaaa", "one")), mark(item("aaaaaaaaaaaa", "one")))
    }
}
