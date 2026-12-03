package com.silencelen.huginn

import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.QueuedEdits
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A message pulled from the queue by Edit or Delete never comes back on a COLD read,
 * which is how the phone reads a session every time its screen starts.
 *
 * The records (shapes as lib/ccqueue.js documents them for Claude Code 2.1.322):
 *   user "start" 10:00:00, assistant "working" 10:00:01,
 *   enqueue "fix it" 10:00:02.100, enqueue "go" 10:00:05.200,
 *   popAll "fix it" + popAll "go" 10:00:20 (Delete on "go": Up pulled both),
 *   enqueue "fix it" 10:00:21.500 (typed back, a new id),
 *   assistant "still working" 10:00:30, then EITHER
 *     remove "fix it" 10:00:40 (absorbed mid-turn), assistant "done" 10:00:50
 *   OR
 *     dequeue 10:00:40, user "fix it" 10:00:41 (its echo), assistant "done" 10:00:50.
 *
 * A reader that ignored popAll credited the delivery to the PULLED copy: the deleted
 * "go" and the typed-back "fix it" then stayed "queued" for good, or the drain drew
 * "go" as sent. The pages are appd's own cold reads of those records
 * (readTranscript(path, {})), and the pulled copies are not in them.
 */
class QueuedPulledColdReadTest {

    private val json = Json { ignoreUnknownKeys = true }

    // lib/ccqueue.js wire(): the queue right after the edit, the typed-back message alone.
    private val afterEdit = json.decodeFromString<CcQueue>(
        """{"certain":true,"items":[{"id":"8d1c38b5d076","text":"fix it","at":1796119221500,"system":false,"editable":true,"truncated":false}]}""",
    )

    // appd's cold reads: right after the edit (the first seven records), and the two endings.
    private val coldAfterEdit = json.decodeFromString<TranscriptPage>(
        """{"events":[{"seq":1,"kind":"user","ts":1796119200,"sidechain":false,"text":"start"},{"seq":2,"kind":"assistant","ts":1796119201,"sidechain":false,"text":"working"},{"seq":3,"kind":"user","ts":1796119221,"sidechain":false,"text":"fix it","queued":true}],"deliveredQueued":[]}""",
    )
    private val coldAfterRemove = json.decodeFromString<TranscriptPage>(
        """{"events":[{"seq":1,"kind":"user","ts":1796119200,"sidechain":false,"text":"start"},{"seq":2,"kind":"assistant","ts":1796119201,"sidechain":false,"text":"working"},{"seq":3,"kind":"assistant","ts":1796119230,"sidechain":false,"text":"still working"},{"seq":4,"kind":"user","ts":1796119240,"sidechain":false,"text":"fix it"},{"seq":5,"kind":"assistant","ts":1796119250,"sidechain":false,"text":"done"}],"deliveredQueued":[]}""",
    )
    private val coldAfterDrain = json.decodeFromString<TranscriptPage>(
        """{"events":[{"seq":1,"kind":"user","ts":1796119200,"sidechain":false,"text":"start"},{"seq":2,"kind":"assistant","ts":1796119201,"sidechain":false,"text":"working"},{"seq":3,"kind":"assistant","ts":1796119230,"sidechain":false,"text":"still working"},{"seq":4,"kind":"user","ts":1796119240,"sidechain":false,"text":"fix it"},{"seq":5,"kind":"assistant","ts":1796119250,"sidechain":false,"text":"done"}],"deliveredQueued":[]}""",
    )

    private fun List<TranscriptEvent>.said(text: String) = count { it.kind == "user" && it.text == text }

    @Test
    fun `right after the edit the typed-back message is the one bubble, with its Edit and Delete`() {
        val shown = QueuedEdits.withQueued(coldAfterEdit.events, afterEdit)
        assertEquals(0, shown.said("go"), "the deleted message is on screen")
        val fixIt = shown.filter { it.kind == "user" && it.text == "fix it" }
        assertEquals(listOf("8d1c38b5d076"), fixIt.map { it.pendingId }, "one message, drawn as $fixIt")
        assertTrue(fixIt.single().queued)
    }

    @Test
    fun `a cold read after the survivor was absorbed draws it once, not also queued`() {
        // The queue as polled after the delivery, and as polled a moment before it.
        for (queue in listOf(CcQueue(certain = true), afterEdit)) {
            val shown = QueuedEdits.withQueued(coldAfterRemove.events, queue)
            assertEquals(0, shown.said("go"), "the deleted message is on screen")
            assertEquals(1, shown.said("fix it"), "the delivered survivor is drawn ${shown.said("fix it")} times")
            assertEquals(0, shown.count { it.queued }, "a delivered message still says queued")
        }
    }

    @Test
    fun `a cold read after the queue drained never draws the deleted message as sent`() {
        for (queue in listOf(CcQueue(certain = true), afterEdit)) {
            val shown = QueuedEdits.withQueued(coldAfterDrain.events, queue)
            assertEquals(0, shown.said("go"), "the DELETED message is drawn as a sent one")
            assertEquals(1, shown.said("fix it"), "the delivered survivor is drawn ${shown.said("fix it")} times")
            assertEquals(0, shown.count { it.queued }, "a delivered message still says queued")
        }
    }
}
