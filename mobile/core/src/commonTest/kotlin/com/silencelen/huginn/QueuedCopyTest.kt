package com.silencelen.huginn

import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.QueuedEdits
import com.silencelen.huginn.ui.mergeTranscriptPage
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ONE bubble per queued message (reported 12-02: while a session worked, one
 * queued message was drawn twice, footed `queued` and then `queued · Edit · Delete`).
 *
 * The daemon's transcript reader draws a message waiting in Claude Code's queue
 * itself: its `enqueue` record becomes a `user` event marked `queued`, with no
 * pendingId (lib/transcript.js). The session's queue (`ccQueue`, lib/ccqueue.js)
 * is replayed from the SAME record. withQueued drew every queue item that no
 * DELIVERED message accounted for, so the transcript's copy and the item were two
 * bubbles of one message. They are one enqueue: the same words stamped in the same
 * second (the copy's `ts` is seconds, the item's `at` milliseconds), paired in
 * order — never by the words alone, so a message really sent twice stays two.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class QueuedCopyTest {

    private val json = Json { ignoreUnknownKeys = true }

    /*
     * What the daemon answers for the first five records of
     * server/appd/test/fixtures/transcripts/queue-operations-2.1.322.jsonl (a real
     * Claude Code 2.1.322 session: one message drained, two typed while Claude
     * worked, and a task notification sharing the queue): the transcript page as
     * lib/transcript.js reads it, and the queue as lib/ccqueue.js replays it.
     */
    private val page = json.decodeFromString<TranscriptPage>(
        """{"events":[{"seq":1,"kind":"user","ts":1795920002,"sidechain":false,"text":"queued two: say banana"},{"seq":2,"kind":"system","ts":1795920021,"sidechain":false,"text":"Background command \"Wait 25 seconds in the background\" completed (exit code 0)"},{"seq":3,"kind":"user","ts":1795920017,"sidechain":false,"text":"queued three: say cherry","queued":true},{"seq":4,"kind":"user","ts":1795920019,"sidechain":false,"text":"queued four: say date","queued":true}],"deliveredQueued":[]}""",
    )
    private val queue = json.decodeFromString<CcQueue>(
        """{"certain":true,"items":[{"id":"f3fddfb3ba9f","text":"queued three: say cherry","at":1795920017802,"system":false,"editable":true,"truncated":false},{"id":"a14acffce139","text":"queued four: say date","at":1795920019233,"system":false,"editable":true,"truncated":false},{"id":"efcba5778b52","text":"<task-notification>\n<task-id>bxoytl249</task-id>\n<tool-use-id>toolu_01C2fX48b6MN48GbJHKdmFDc</tool-use-id>\n<output-file>/tmp/work/verify\n<status>completed</status>\n<summary>Background command \"Wait 25 seconds in the background\" completed (exit code 0)</summary>\n</task-notification>","at":1795920021726,"system":true,"editable":false,"truncated":false}]}""",
    )
    private val three = "queued three: say cherry"
    private val four = "queued four: say date"

    private fun copy(seq: Int, text: String, ts: Long?, queued: Boolean = true) =
        TranscriptEvent(seq = seq, kind = "user", text = text, ts = ts, queued = queued)

    private fun item(id: String, text: String, at: Long?) =
        CcQueueItem(id = id, text = text, at = at, editable = true)

    private val base = listOf(copy(1, "hello", 900L, queued = false), TranscriptEvent(seq = 2, kind = "assistant", text = "hi"))

    private fun List<TranscriptEvent>.waiting() = filter { it.queued }

    // ------------------------------------------------------------ Q1 the owner's case

    @Test
    fun `the owner's case on a real transcript - each waiting message is one bubble, bound to its item`() {
        val shown = QueuedEdits.withQueued(page.events, queue)
        assertEquals(1, shown.count { it.text == three }, "the cherry message drawn more than once")
        assertEquals(1, shown.count { it.text == four }, "the date message drawn more than once")
        assertEquals(listOf("f3fddfb3ba9f", "a14acffce139"), shown.waiting().map { it.pendingId })
        assertEquals(page.events.size, shown.size, "a bubble was added for a message the transcript already draws")
    }

    @Test
    fun `the one bubble is drawn where the transcript has the message`() {
        val shown = QueuedEdits.withQueued(page.events, queue)
        assertEquals(page.events.map { it.text }, shown.map { it.text })
        assertEquals(page.events.map { it.ts }, shown.map { it.ts })
    }

    @Test
    fun `one message queued while the session works is one bubble with its id`() {
        val events = base + copy(3, "also fix the header", 1_796_205_605L)
        val q = CcQueue(certain = true, items = listOf(item("07ca884b4d05", "also fix the header", 1_796_205_605_450L)))
        val shown = QueuedEdits.withQueued(events, q)
        assertEquals(1, shown.waiting().size)
        assertEquals("07ca884b4d05", shown.waiting().single().pendingId)
        val a = QueuedEdits.sessionActions(shown.waiting().single().pendingId, q, QueuedEdits.State())
        assertTrue(a.edit && a.delete && a.enabled, "the one bubble carries Edit and Delete")
    }

    @Test
    fun `a message longer than the wire carries is one bubble, whole, with Delete and no Edit`() {
        // The queue's words are cut at 4 KB on the wire; the transcript's copy is whole.
        val long = "x".repeat(5_000)
        val events = base + copy(3, long, 1_000L)
        val cut = CcQueueItem(id = "aaaaaaaaaaaa", text = long.take(4_096), at = 1_000_400L, editable = true, truncated = true)
        val q = CcQueue(certain = true, items = listOf(cut))
        val shown = QueuedEdits.withQueued(events, q)
        assertEquals(events.size, shown.size)
        assertEquals("aaaaaaaaaaaa", shown.waiting().single().pendingId)
        assertEquals(long, shown.waiting().single().text, "the bubble shows the cut words")
        val a = QueuedEdits.sessionActions("aaaaaaaaaaaa", q, QueuedEdits.State())
        assertTrue(a.delete && !a.edit)
    }

    // ------------------------------------------------------- Q2 the same words twice

    @Test
    fun `the same words sent twice are two bubbles, each bound to its own send`() {
        val events = base + copy(3, "ok", 1_000L) + copy(4, "ok", 1_003L)
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "ok", 1_000_400L), item("bbbbbbbbbbbb", "ok", 1_003_100L)))
        val shown = QueuedEdits.withQueued(events, q)
        assertEquals(listOf("aaaaaaaaaaaa", "bbbbbbbbbbbb"), shown.waiting().map { it.pendingId })
        assertEquals(events.size, shown.size)
    }

    @Test
    fun `twins sent in the same second are still two, in order`() {
        val events = base + copy(3, "go", 1_000L) + copy(4, "go", 1_000L)
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "go", 1_000_400L), item("bbbbbbbbbbbb", "go", 1_000_400L)))
        val shown = QueuedEdits.withQueued(events, q)
        assertEquals(listOf("aaaaaaaaaaaa", "bbbbbbbbbbbb"), shown.waiting().map { it.pendingId })
        assertEquals(events.size, shown.size)
    }

    @Test
    fun `a delivered message with the same words stays a sent bubble beside the queued one`() {
        val events = base + copy(3, "ok", 900L, queued = false) + TranscriptEvent(seq = 4, kind = "assistant", text = "done") +
            copy(5, "ok", 1_000L)
        val q = CcQueue(certain = true, items = listOf(item("aaaaaaaaaaaa", "ok", 1_000_200L)))
        val shown = QueuedEdits.withQueued(events, q)
        assertEquals(2, shown.count { it.text == "ok" })
        assertNull(shown[2].pendingId, "the sent one is not the queued one")
        assertEquals("aaaaaaaaaaaa", shown.waiting().single().pendingId)
    }

    @Test
    fun `an older copy with the same words is not the new message - identity, not text`() {
        // A copy the queue no longer holds (it went before this client knew), then
        // the same words sent again: the item binds to its OWN enqueue.
        val events = base + copy(3, "ok", 1_000L) + copy(4, "ok", 5_000L)
        val q = CcQueue(certain = true, items = listOf(item("bbbbbbbbbbbb", "ok", 5_000_300L)))
        val shown = QueuedEdits.withQueued(events, q)
        assertEquals(events.size, shown.size)
        assertNull(shown[2].pendingId, "the older copy took the new message's id")
        assertEquals("bbbbbbbbbbbb", shown[3].pendingId)
    }

    // ---------------------------------------------------------------- Q3 delivery

    @Test
    fun `delivery in any order is one bubble that stays where it was`() {
        val t = "also fix the header"
        val waitingCopy = copy(3, t, 1_796_205_605L)
        val sentCopy = waitingCopy.copy(queued = false)
        val q = CcQueue(certain = true, items = listOf(item("07ca884b4d05", t, 1_796_205_605_450L)))
        val gone = CcQueue(certain = true, items = emptyList())
        val states = mapOf(
            "both waiting" to QueuedEdits.withQueued(base + waitingCopy, q),
            "transcript first" to QueuedEdits.withQueued(base + sentCopy, q),
            "queue first" to QueuedEdits.withQueued(base + waitingCopy, gone),
            "both delivered" to QueuedEdits.withQueued(base + sentCopy, gone),
        )
        states.forEach { (name, shown) ->
            assertEquals(1, shown.count { it.text == t }, "$name: drawn ${shown.count { it.text == t }} times")
            assertEquals(2, shown.indexOfFirst { it.text == t }, "$name: the bubble moved")
        }
        assertEquals("07ca884b4d05", states.getValue("both waiting")[2].pendingId)
        assertNull(states.getValue("queue first")[2].pendingId, "a message Claude took offers no actions")
        assertTrue(states.getValue("queue first")[2].queued, "and keeps its label until the transcript says it was delivered")
        listOf("transcript first", "both delivered").forEach { assertTrue(!states.getValue(it)[2].queued, "$it: still labelled queued") }
    }

    @Test
    fun `delivery reported through the real merge leaves one bubble per message`() {
        // The poll after: the transcript says the cherry message was delivered; the
        // queue on screen is still the one from before.
        val merged = mergeTranscriptPage(page, TranscriptPage(deliveredQueued = listOf(three), nextOffset = 1L))
        val shown = QueuedEdits.withQueued(merged.events, queue)
        assertEquals(1, shown.count { it.text == three })
        assertEquals(1, shown.count { it.text == four })
        assertEquals(listOf("a14acffce139"), shown.waiting().map { it.pendingId })
    }

    // ------------------------------------------------------------- Q5 unchanged

    @Test
    fun `an older daemon with no queue on the wire draws the transcript as it is`() {
        assertEquals(page.events, QueuedEdits.withQueued(page.events, null))
    }

    @Test
    fun `a queue item the transcript does not show yet is still drawn after the last event`() {
        val q = CcQueue(certain = true, items = listOf(item("07ca884b4d05", "also fix the header", 1_796_205_605_450L)))
        val shown = QueuedEdits.withQueued(base, q)
        assertEquals(base.size + 1, shown.size)
        assertEquals("07ca884b4d05", shown.last().pendingId)
    }

    @Test
    fun `the bubble keeps its row when the transcript copy arrives`() {
        // The queue is often read before the transcript: the item is drawn alone,
        // then the copy lands. Same row identity, so an Edit already open survives.
        val t = "also fix the header"
        val q = CcQueue(certain = true, items = listOf(item("07ca884b4d05", t, 1_796_205_605_450L)))
        val alone = QueuedEdits.withQueued(base, q).single { it.queued }
        val onCopy = QueuedEdits.withQueued(base + copy(3, t, 1_796_205_605L), q)
        assertEquals(1, onCopy.count { it.queued })
        assertEquals(alone.seq, onCopy.single { it.queued }.seq)
    }
}
