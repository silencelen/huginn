package com.silencelen.huginn

import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.HistoryWindow
import com.silencelen.huginn.ui.QueuedEdits
import com.silencelen.huginn.ui.Seam
import com.silencelen.huginn.ui.TranscriptWindow
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Both clients now land every tail page through [HistoryWindow.tail], and every page
 * read below a detached window through [HistoryWindow.append], not through
 * mergeTranscriptPage. A message pulled back out of the queue (Edit or Delete from
 * another client, or before a restart) must leave the conversation on those paths
 * too, exactly as QueuedPulledFollowerTest pins it for the plain tail merge: a
 * window that only cleared `deliveredQueued` drew the pulled copies footed `queued`
 * for good.
 *
 * The pages are QueuedPulledFollowerTest's: appd's own reads over "fix it" and "go"
 * queued, then Delete on "go" from another client (Up pulled both, "fix it" typed
 * back under a new id), the resumed read naming both pulled copies.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class QueuedPulledWindowTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val first = json.decodeFromString<TranscriptPage>(
        """{"events":[{"seq":1,"kind":"user","ts":1796119200,"sidechain":false,"text":"start"},{"seq":2,"kind":"assistant","ts":1796119201,"sidechain":false,"text":"working"},{"seq":3,"kind":"user","ts":1796119202,"sidechain":false,"text":"fix it","queued":true},{"seq":4,"kind":"user","ts":1796119205,"sidechain":false,"text":"go","queued":true}],"deliveredQueued":[],"nextOffset":760}""",
    )
    private val next = json.decodeFromString<TranscriptPage>(
        """{"events":[{"seq":1,"kind":"user","ts":1796119221,"sidechain":false,"text":"fix it","queued":true}],"deliveredQueued":[],"pulledQueued":["fix it","go"],"nextOffset":1228,"windowStart":760}""",
    )
    private val afterEdit = json.decodeFromString<CcQueue>(
        """{"certain":true,"items":[{"id":"8d1c38b5d076","text":"fix it","at":1796119221500,"system":false,"editable":true,"truncated":false}]}""",
    )

    private fun user(seq: Int, text: String, queued: Boolean = false, ts: Long? = null) =
        TranscriptEvent(seq = seq, kind = "user", text = text, queued = queued, ts = ts)

    private fun opened(): TranscriptWindow = HistoryWindow.tail(TranscriptWindow(), first, reading = false)

    private fun assertDrawnOnce(events: List<TranscriptEvent>) {
        val shown = QueuedEdits.withQueued(events, afterEdit)
        val fixIt = shown.filter { it.kind == "user" && it.text == "fix it" }
        assertEquals(listOf("8d1c38b5d076"), fixIt.map { it.pendingId }, "one message, drawn as $fixIt")
        assertEquals(0, shown.count { it.kind == "user" && it.text == "go" }, "the deleted message still says queued")
    }

    @Test
    fun `following the tail, a pulled message leaves the window`() {
        val w = HistoryWindow.tail(opened(), next, reading = false)
        assertDrawnOnce(w.page!!.events)
    }

    @Test
    fun `reading history above the tail, a pulled message leaves the window`() {
        val w = HistoryWindow.tail(opened(), next, reading = true)
        assertDrawnOnce(w.page!!.events)
    }

    @Test
    fun `a detached window drops a pulled message it holds, as it clears a delivered one`() {
        val o = opened()
        val detached = o.copy(end = 760L)
        val w = HistoryWindow.tail(detached, next, reading = true)
        // Both pulled copies leave; the typed-back "fix it" is a tail row, which a
        // detached window does not take (it comes back with "Jump to latest").
        assertEquals(listOf("start", "working"), w.page!!.events.map { it.text }, "a pulled copy stayed in the window")
        assertEquals(760L, w.end, "the window stays where the reader is")
    }

    @Test
    fun `only as many copies leave the window as were pulled, the oldest first`() {
        val current = TranscriptPage(events = listOf(user(1, "ok", queued = true, ts = 2), user(2, "ok", queued = true, ts = 5)), nextOffset = 100L)
        val w0 = TranscriptWindow(current, start = 0L, seams = listOf(Seam(1, 0L)))
        val w = HistoryWindow.tail(w0, TranscriptPage(pulledQueued = listOf("ok"), nextOffset = 120L, windowStart = 100L), reading = false)
        assertEquals(listOf(5L), w.page!!.events.map { it.ts }, "the copy left is not the one still waiting")
    }

    @Test
    fun `a delivery and a pull of the same words in one tail page - the older copy was delivered`() {
        val current = TranscriptPage(events = listOf(user(1, "ok", queued = true, ts = 2), user(2, "ok", queued = true, ts = 5)), nextOffset = 100L)
        val w0 = TranscriptWindow(current, start = 0L, seams = listOf(Seam(1, 0L)))
        val page = TranscriptPage(deliveredQueued = listOf("ok"), pulledQueued = listOf("ok"), nextOffset = 120L, windowStart = 100L)
        val w = HistoryWindow.tail(w0, page, reading = false)
        assertEquals(listOf(2L to false), w.page!!.events.map { it.ts to it.queued })
    }

    @Test
    fun `a page read below a detached window drops a pulled message above it, and keeps its own rows`() {
        val current = TranscriptPage(events = listOf(user(1, "start"), user(2, "go", queued = true)), nextOffset = 100L)
        val w0 = TranscriptWindow(current, start = 0L, end = 100L, seams = listOf(Seam(1, 0L)))
        val below = TranscriptPage(events = listOf(user(1, "next")), pulledQueued = listOf("go"), nextOffset = 200L, windowStart = 100L)
        val w = HistoryWindow.append(w0, listOf(below), end = 200L, tail = 300L)
        assertEquals(listOf("start", "next"), w.page!!.events.map { it.text })
        assertEquals(0L, w.start, "a pulled message leaving is not a cut of the oldest rows")
        assertEquals(200L, w.end)
    }

    @Test
    fun `a sent message with the same words is never taken for a pulled one in the window`() {
        val current = TranscriptPage(events = listOf(user(1, "ok"), user(2, "ok", queued = true)), nextOffset = 100L)
        val w0 = TranscriptWindow(current, start = 0L, seams = listOf(Seam(1, 0L)))
        val w = HistoryWindow.tail(w0, TranscriptPage(pulledQueued = listOf("ok"), nextOffset = 120L, windowStart = 100L), reading = false)
        assertEquals(listOf(false), w.page!!.events.map { it.queued }, "the sent message went instead of the waiting one")
    }

    @Test
    fun `a tail page from an older daemon leaves the waiting copies in the window alone`() {
        val w = HistoryWindow.tail(opened(), TranscriptPage(nextOffset = 900L, windowStart = 760L), reading = false)
        assertEquals(2, w.page!!.events.count { it.queued })
        assertTrue(w.page!!.events.any { it.text == "go" })
    }
}
