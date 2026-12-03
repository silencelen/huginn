package com.silencelen.huginn

import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.QueuedEdits
import com.silencelen.huginn.ui.mergeTranscriptPage
import com.silencelen.huginn.ui.mergeTranscriptTail
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A client that did NOT make the edit — the desktop while the phone edits, either one
 * after a restart — follows the session live, and a pulled message leaves its view too.
 *
 * The records as QueuedPulledColdReadTest: "fix it" and "go" queued, Delete on "go"
 * from another client (Up pulled both, "fix it" typed back under a new id). This
 * client's pages are appd's own reads: readTranscript(path, {}) over the first four
 * records, then the read resumed from its nextOffset over the popAll pair and the
 * typed-back enqueue, which names the two pulled copies in `pulledQueued`. Before
 * that field, the follower drew the pulled "fix it" footed `queued`, the typed-back
 * one footed `queued · Edit · Delete`, and the deleted "go" footed `queued`, forever.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class QueuedPulledFollowerTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val first = json.decodeFromString<TranscriptPage>(
        """{"events":[{"seq":1,"kind":"user","ts":1796119200,"sidechain":false,"text":"start"},{"seq":2,"kind":"assistant","ts":1796119201,"sidechain":false,"text":"working"},{"seq":3,"kind":"user","ts":1796119202,"sidechain":false,"text":"fix it","queued":true},{"seq":4,"kind":"user","ts":1796119205,"sidechain":false,"text":"go","queued":true}],"deliveredQueued":[],"nextOffset":760}""",
    )
    private val next = json.decodeFromString<TranscriptPage>(
        """{"events":[{"seq":1,"kind":"user","ts":1796119221,"sidechain":false,"text":"fix it","queued":true}],"deliveredQueued":[],"pulledQueued":["fix it","go"],"nextOffset":1228}""",
    )
    private val afterEdit = json.decodeFromString<CcQueue>(
        """{"certain":true,"items":[{"id":"8d1c38b5d076","text":"fix it","at":1796119221500,"system":false,"editable":true,"truncated":false}]}""",
    )

    private fun user(seq: Int, text: String, queued: Boolean = false, ts: Long? = null) =
        TranscriptEvent(seq = seq, kind = "user", text = text, queued = queued, ts = ts)

    @Test
    fun `a client that did not make the edit draws each queued message once`() {
        val events = mergeTranscriptPage(first, next).events
        val shown = QueuedEdits.withQueued(events, afterEdit)
        val fixIt = shown.filter { it.kind == "user" && it.text == "fix it" }
        assertEquals(listOf("8d1c38b5d076"), fixIt.map { it.pendingId }, "one message, drawn as $fixIt")
        assertEquals(0, shown.count { it.kind == "user" && it.text == "go" }, "the deleted message still says queued")
    }

    @Test
    fun `only as many copies leave as were pulled, the oldest first`() {
        val current = TranscriptPage(events = listOf(user(0, "ok", queued = true, ts = 2), user(1, "ok", queued = true, ts = 5)))
        val merged = mergeTranscriptPage(current, TranscriptPage(pulledQueued = listOf("ok"), nextOffset = 1L))
        assertEquals(listOf(5L), merged.events.map { it.ts }, "the copy left is not the one still waiting")
    }

    @Test
    fun `a sent message with the same words is never taken for a pulled one`() {
        val current = TranscriptPage(events = listOf(user(0, "ok"), user(1, "ok", queued = true)))
        val merged = mergeTranscriptPage(current, TranscriptPage(pulledQueued = listOf("ok"), nextOffset = 1L))
        assertEquals(listOf(false), merged.events.map { it.queued }, "the sent message went instead of the waiting one")
    }

    @Test
    fun `a delivery and a pull of the same words in one page - the older copy was delivered`() {
        val current = TranscriptPage(events = listOf(user(0, "ok", queued = true, ts = 2), user(1, "ok", queued = true, ts = 5)))
        val page = TranscriptPage(deliveredQueued = listOf("ok"), pulledQueued = listOf("ok"), nextOffset = 1L)
        val merged = mergeTranscriptPage(current, page)
        assertEquals(listOf(2L to false), merged.events.map { it.ts to it.queued })
    }

    @Test
    fun `a pulled message leaving is not a trim of the oldest records`() {
        val current = TranscriptPage(events = listOf(user(0, "start"), user(1, "go", queued = true)))
        val tail = mergeTranscriptTail(current, TranscriptPage(events = listOf(user(0, "next")), pulledQueued = listOf("go"), nextOffset = 1L))
        assertEquals(listOf("start", "next"), tail.page.events.map { it.text })
        assertEquals(0, tail.droppedEarlier, "a reader's history start would skip a record that is still there")
    }

    @Test
    fun `a page from an older daemon leaves the waiting copies alone`() {
        val merged = mergeTranscriptPage(first, TranscriptPage(nextOffset = 1L))
        assertEquals(2, merged.events.count { it.queued })
        assertTrue(merged.events.any { it.text == "go" })
    }
}
