package com.silencelen.huginn

import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.ScreenQueueFeed
import com.silencelen.huginn.data.SessionList
import com.silencelen.huginn.ui.QueuedEdits
import com.silencelen.huginn.ui.SendQueue
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * appd 3.29: `/screen` carries the queued items only when the queue changed
 * since the poll's last frame (the poll echoes `ccQueueHash` as `qheld`), and
 * the session list carries a count and `certain` per row. [ScreenQueueFeed] is
 * the one implementation both shells' pane polls use.
 */
class ScreenQueueFeedTest {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
    private fun frame(body: String) = json.decodeFromString<Screen>(body)

    private val full = """{"hash":"s1","lines":[],"ccQueueHash":"q1","ccQueue":{"certain":true,"count":2,"items":[
        {"id":"aaaaaaaaaaaa","text":"use the staging db","at":1000,"editable":true},
        {"id":"bbbbbbbbbbbb","text":"then push","at":2000,"editable":true}]}}"""

    @Test
    fun `nothing held - the first ask sends no hash and the items are held under theirs`() {
        val feed = ScreenQueueFeed()
        assertNull(feed.echo())
        val s = feed.take(frame(full))
        assertEquals(2, s.ccQueue?.items?.size)
        assertEquals("q1", feed.echo())
    }

    @Test
    fun `a frame with only the hash keeps the held queue, the same instance, frame after frame`() {
        val feed = ScreenQueueFeed()
        val first = feed.take(frame(full)).ccQueue
        val second = feed.take(frame("""{"hash":"s2","lines":[],"ccQueueHash":"q1"}""")).ccQueue
        val third = feed.take(frame("""{"hash":"s3","lines":[],"ccQueueHash":"q1"}""")).ccQueue
        assertSame(first, second, "the editor tells polls apart by identity")
        assertSame(first, third)
        assertEquals("q1", feed.echo())
    }

    @Test
    fun `a new hash with its items replaces what is held`() {
        val feed = ScreenQueueFeed()
        feed.take(frame(full))
        val s = feed.take(frame("""{"hash":"s2","lines":[],"ccQueueHash":"q2","ccQueue":{"certain":true,"count":1,"items":[
            {"id":"bbbbbbbbbbbb","text":"then push","at":2000,"editable":true}]}}"""))
        assertEquals(listOf("then push"), s.ccQueue?.items?.map { it.text })
        assertEquals("q2", feed.echo())
    }

    @Test
    fun `an unchanged answer is left alone and holds on to the queue`() {
        val feed = ScreenQueueFeed()
        val held = feed.take(frame(full)).ccQueue
        val u = feed.take(frame("""{"unchanged":true,"hash":"s1"}"""))
        assertTrue(u.unchanged)
        assertNull(u.ccQueue, "the shell keeps the frame on display, queue and all")
        assertEquals("q1", feed.echo())
        assertSame(held, feed.take(frame("""{"hash":"s2","lines":[],"ccQueueHash":"q1"}""")).ccQueue)
    }

    @Test
    fun `a hash this poll does not hold shows no queue and asks for the items next time`() {
        val feed = ScreenQueueFeed()
        feed.take(frame(full))
        val s = feed.take(frame("""{"hash":"s2","lines":[],"ccQueueHash":"q9"}"""))
        assertNull(s.ccQueue, "never a queue under the wrong hash")
        assertNull(feed.echo())
    }

    @Test
    fun `no transcript, and an older daemon that sends no hash`() {
        val feed = ScreenQueueFeed()
        feed.take(frame(full))
        assertNull(feed.take(frame("""{"hash":"s2","lines":[],"ccQueue":null}""")).ccQueue)
        assertNull(feed.echo())
        val old = feed.take(frame("""{"hash":"s3","lines":[],"ccQueue":{"certain":true,"items":[{"id":"cccccccccccc","text":"x","editable":true}]}}"""))
        assertEquals(1, old.ccQueue?.items?.size, "an older daemon's items are used as they come")
        assertNull(feed.echo(), "and nothing is held without a hash")
    }

    @Test
    fun `the queue editor acts on the right item after a frame that carried only the hash`() {
        val feed = ScreenQueueFeed()
        val polled = feed.take(frame(full)).ccQueue
        val after = assertNotNull(feed.take(frame("""{"hash":"s2","lines":[],"ccQueueHash":"q1"}""")).ccQueue)
        val state = QueuedEdits.State()
        val del = QueuedEdits.sessionActions("bbbbbbbbbbbb", after, state)
        assertTrue(del.edit && del.delete && del.enabled, "Edit and Delete are offered on the held item")
        assertEquals("bbbbbbbbbbbb", after.items[1].id)
        // An edit answered against that queue is shown until the hash moves.
        val busy = assertNotNull(state.begin("bbbbbbbbbbbb"))
        val fresh = CcQueue(certain = true, count = 1, items = listOf(after.items[0]))
        val done = busy.finish("bbbbbbbbbbbb", com.silencelen.huginn.data.QueueEditResult(ok = true, result = "deleted", ccQueue = fresh), "then push", polled = after)
        assertSame(fresh, done.queue(feed.take(frame("""{"hash":"s3","lines":[],"ccQueueHash":"q1"}""")).ccQueue))
        assertSame(polled, after)
        val moved = feed.take(frame("""{"hash":"s4","lines":[],"ccQueueHash":"q2","ccQueue":{"certain":true,"count":1,"items":[
            {"id":"aaaaaaaaaaaa","text":"use the staging db","at":1000,"editable":true}]}}""")).ccQueue
        assertEquals(listOf("aaaaaaaaaaaa"), done.queue(moved)?.items?.map { it.id }, "a new poll wins once the queue moved")
    }

    @Test
    fun `a list row's queue is the count and certain, and the row mark counts certain typed messages`() {
        val list = json.decodeFromString<SessionList>(
            """{"sessions":[
              {"name":"w1","pendingSends":1,"ccQueue":{"certain":true,"count":2}},
              {"name":"w2","ccQueue":{"certain":false,"count":3}},
              {"name":"w3","ccQueue":{"certain":true,"items":[{"id":"a","text":"x"},{"id":"b","text":"<task-notification>","system":true}]}},
              {"name":"w4","ccQueue":null}
            ]}""",
        )
        val (w1, w2, w3, w4) = list.sessions
        assertEquals(2, w1.ccQueue?.typedCount)
        assertEquals("3 queued", SendQueue.rowMark(w1.pendingSends, SendQueue.ccQueued(w1.ccQueue)))
        assertEquals(0, SendQueue.ccQueued(w2.ccQueue), "an uncertain count is not drawn")
        assertEquals(1, SendQueue.ccQueued(w3.ccQueue), "an older daemon's items, harness ones not counted")
        assertEquals(0, SendQueue.ccQueued(w4.ccQueue))
        assertNull(SendQueue.rowMark(0, 0))
        assertEquals("3 queued", SendQueue.rowMark(3), "the daemon's held sends alone, as before")
    }
}
