package com.silencelen.huginn

import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.ScreenQueueFeed
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.QueuedEdits
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Whichever of a session's messages is changed, all that wait are typed anew: each stays the one it was, and is there once. */
class QueuedRetypedTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    private fun item(id: String, text: String, at: Long, first: String? = null) =
        """{"id":"$id","text":"$text","at":$at,"editable":true${first?.let { ",\"first\":\"$it\"" }.orEmpty()}}"""

    /** What a poll brings: the queue [named] so, with [items] in it, and [more]. */
    private fun frame(named: String, vararg items: String, more: String = "") =
        json.decodeFromString<Screen>("""{"hash":"s-$named","lines":[],"ccQueueHash":"$named","ccQueue":{"certain":true,"count":${items.size}$more,"items":[${items.joinToString()}]}}""")

    private val before = frame("q1", item("aaaaaaaaaaaa", "One", 1_000_100), item("bbbbbbbbbbbb", "Two", 1_000_300))
    /** The first is being changed: until that is done the server tells of them as they were. */
    private val out = ""","changing":true"""
    private val during = frame("q2", item("aaaaaaaaaaaa", "One", 1_000_100), item("bbbbbbbbbbbb", "Two", 1_000_300), more = out)
    private val after = frame("q4", item("cccccccccccc", "One, changed", 1_010_100, "aaaaaaaaaaaa"), item("dddddddddddd", "Two", 1_010_300, "bbbbbbbbbbbb"))

    private val none = QueuedEdits.State()
    private val said = TranscriptEvent(seq = 1, kind = "user", text = "Two", ts = 900)

    /** A message that waits, as the transcript has it. */
    private fun copy(seq: Int, text: String, ts: Long) = TranscriptEvent(seq = seq, kind = "user", text = text, ts = ts, queued = true)

    @Test
    fun `until all are back they are shown as they were`() {
        val feed = ScreenQueueFeed()
        val was = assertNotNull(feed.take(before).ccQueue)
        val now = assertNotNull(feed.take(during).ccQueue)
        assertTrue(now.changing)
        assertEquals(was.items, now.items)
        assertSame(now, feed.take(json.decodeFromString("""{"hash":"s","lines":[],"ccQueueHash":"q2"}""")).ccQueue, "nothing on the screen is drawn anew meanwhile")
        val done = assertNotNull(feed.take(after).ccQueue)
        assertFalse(done.changing)
        assertEquals(was.items.map { it.key }, done.items.map { it.key })
        assertEquals(listOf("cccccccccccc", "dddddddddddd"), done.items.map { it.id })
    }

    @Test
    fun `each is there once and in its row, whichever of the queue and the transcript is read first`() {
        val feed = ScreenQueueFeed()
        val (first, midway, done) = listOf(before, during, after).map { feed.take(it).ccQueue }
        val old = listOf(copy(2, "One", 1_000), copy(3, "Two", 1_000))
        val new = listOf(copy(4, "One, changed", 1_010), copy(5, "Two", 1_010))
        fun rows(events: List<TranscriptEvent>, queue: CcQueue?) = QueuedEdits.withQueued(listOf(said) + events, queue).also { assertEquals(said, it.first()) }.drop(1)
        val began = rows(old, first)
        assertEquals(listOf("aaaaaaaaaaaa" to "One", "bbbbbbbbbbbb" to "Two"), began.map { it.pendingId to it.text })
        for ((what, now) in listOf(
            "they are out of the queue, and still in the transcript" to rows(old, midway),
            "they are gone from both" to rows(emptyList(), midway),
            "the first is typed back" to rows(new.take(1), midway),
            "all are, and the queue does not say so yet" to rows(new, midway),
            "the queue says so, and the transcript does not" to rows(old, done),
            "neither has the other's" to rows(emptyList(), done),
            "both do" to rows(new, done),
        )) {
            assertEquals(began.map { it.pendingId to it.seq }, now.map { it.pendingId to it.seq }, what)
            assertTrue(now.all { it.queued }, what)
        }
        assertEquals(listOf("One, changed", "Two"), rows(old, done).map { it.text })
        // What was typed after that waits as well, though the queue does not say so yet.
        assertEquals(listOf(null, "aaaaaaaaaaaa", "bbbbbbbbbbbb"), rows(old + copy(6, "Three", 1_011), done).map { it.pendingId })
        // One of them that was sent meanwhile does not.
        assertEquals(listOf(null, "bbbbbbbbbbbb"), rows(listOf(TranscriptEvent(seq = 4, kind = "user", text = "One, changed", ts = 1_012)), done).map { it.pendingId })
    }

    @Test
    fun `one that was sent before a change is none of those that wait, though it says the same`() {
        // It was written before the other, and stands where it was taken.
        val sent = TranscriptEvent(seq = 2, kind = "user", text = "Two", ts = 1_005)
        val midway = ScreenQueueFeed().take(during).ccQueue
        val new = listOf(copy(4, "One, changed", 1_010), copy(5, "Two", 1_010))
        fun rows(vararg more: TranscriptEvent) = QueuedEdits.withQueued(listOf(said, sent) + more, midway).drop(1)
        for ((what, now) in listOf("none is back" to rows(), "one is" to rows(new[0]), "both are" to rows(*new.toTypedArray()))) {
            assertEquals(sent, now.first(), what)
            assertEquals(listOf("aaaaaaaaaaaa", "bbbbbbbbbbbb"), now.filter { it.queued }.map { it.pendingId }, what)
        }
        // One of them that is taken once it is back is there once.
        assertEquals(listOf(null, null, "aaaaaaaaaaaa"), rows(new[0], TranscriptEvent(seq = 5, kind = "user", text = "Two", ts = 1_010)).map { it.pendingId })
    }

    @Test
    fun `they are known by the first of their ids, and nobody changes another one until all are back`() {
        val feed = ScreenQueueFeed()
        val can = listOf(before, during, after).map { QueuedEdits.sessionActions("bbbbbbbbbbbb", feed.take(it).ccQueue, none) }
        assertEquals(listOf(true, false, true), can.map { it.enabled })
        assertTrue(can.all { it.edit && it.delete })
        assertFalse(QueuedEdits.sessionActions("dddddddddddd", feed.take(after).ccQueue, none).any)
    }

    @Test
    fun `what the answer says is shown at once, though the last poll was from before`() {
        val feed = ScreenQueueFeed()
        val was = feed.take(before).ccQueue
        val busy = assertNotNull(none.begin("aaaaaaaaaaaa"))
        // Its own request is out before any poll can say that they are.
        assertEquals(true, busy.queue(was)?.changing)
        assertEquals(was?.items, busy.queue(was)?.items)
        val midway = feed.take(during).ccQueue
        val answer = ScreenQueueFeed().take(after).ccQueue
        val done = busy.finish("aaaaaaaaaaaa", QueueEditResult(ok = true, result = "edited", ccQueue = answer), "One", was)
        assertSame(answer, done.queue(midway))
        val next = feed.take(after).ccQueue
        assertSame(next, done.queue(next))
        // Somebody else changes one after that: these are the ones as they were now, and not those of the answer.
        val again = feed.take(frame("q5", item("cccccccccccc", "One, changed", 1_010_100, "aaaaaaaaaaaa"), item("dddddddddddd", "Two", 1_010_300, "bbbbbbbbbbbb"), more = out)).ccQueue
        assertSame(again, done.queue(again))
    }

    @Test
    fun `a refusal is no news, and what somebody else changes after it is seen as that`() {
        val new = listOf(copy(4, "One, changed", 1_010), copy(5, "Two", 1_010))
        // Refused as it is, or because the other one was at it already.
        for ((result, told) in listOf("busy" to before, "not_editable" to before, "busy" to during)) {
            val feed = ScreenQueueFeed()
            val was = feed.take(before).ccQueue
            val refused = assertNotNull(none.begin("bbbbbbbbbbbb")).finish("bbbbbbbbbbbb", QueueEditResult(ok = false, result = result, ccQueue = ScreenQueueFeed().take(told).ccQueue), "Two", was)
            assertSame(was, refused.queue(was), result)
            val now = feed.take(during).ccQueue
            assertSame(now, refused.queue(now), result)
            for (typed in 0..2) assertEquals(listOf("aaaaaaaaaaaa", "bbbbbbbbbbbb"), QueuedEdits.withQueued(new.take(typed), refused.queue(now)).map { it.pendingId }, "$result, $typed are back")
            assertFalse(QueuedEdits.sessionActions("aaaaaaaaaaaa", refused.queue(now), refused).enabled, result)
        }
    }

    @Test
    fun `of those that say the same and came in one second the first is the one that went`() {
        for ((apart, gone) in listOf(300L to "?", 1_000L to "")) {
            val copies = (0..2).map { copy(it + 1, "Go on", (1_100_000 + it * apart) / 1000) }
            val items = (0..2).map { item("baaaaaaaaaa$it", "Go on", 1_100_000 + it * apart, "aaaaaaaaaaa$it") }.toTypedArray()

            /** Which of them each row is, in their order: the transcript has [read] of them, and [taken] as sent, and the queue has them from [from] on. */
            fun rows(taken: Int, from: Int, read: Int = 3) = QueuedEdits.withQueued(
                copies.take(read).mapIndexed { i, it -> if (i < taken) it.copy(queued = false) else it }, frame("q", *items.drop(from).toTypedArray()).ccQueue,
            ).joinToString("") { if (!it.queued) "-" else it.pendingId?.takeLast(1) ?: "?" }

            assertEquals("012", rows(taken = 0, from = 0))
            assertEquals("-12", rows(taken = 1, from = 1), "$apart ms apart, the first is sent")
            assertEquals("--2", rows(taken = 2, from = 2), "$apart ms apart, two are")
            assertEquals("-12", rows(taken = 1, from = 0), "$apart ms apart, the queue does not say so yet")
            assertEquals("${gone}12", rows(taken = 0, from = 1), "$apart ms apart, only the queue says so")
            assertEquals("012", rows(taken = 0, from = 0, read = 2), "$apart ms apart, the last is not in the transcript yet")
        }
    }

    @Test
    fun `what is not possible says why, by what it said and by what it was to say`() {
        fun note(result: String, text: String) = QueuedEdits.noteFor(QueueEditResult(ok = false, result = result), text)
        assertEquals(QueuedEdits.GONE, note("gone", "One"))
        assertEquals(QueuedEdits.BANG, note("not_editable", "!ls"))
        assertEquals(QueuedEdits.NOT_EDITABLE, note("not_editable", "One"))
    }

    @Test
    fun `an edit that stopped part-way does not say that nothing was changed`() {
        assertEquals(QueuedEdits.UNKNOWN, QueuedEdits.noteFor(QueueEditResult(result = "unknown"), "One"))
        assertEquals(QueuedEdits.PARTLY, QueuedEdits.noteFor(QueueEditResult(result = "unknown", unsent = listOf("Two")), "One"))
    }
}
