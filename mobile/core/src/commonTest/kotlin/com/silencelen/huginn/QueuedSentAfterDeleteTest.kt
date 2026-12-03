package com.silencelen.huginn

import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.QueuedEdits
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A message the person SENT is drawn after a delete and a same-words send, on a cold read.
 *
 * The records (the shapes lib/ccqueue.js documents for Claude Code 2.1.322):
 *   user "start" 10:00:00, assistant "working" 10:00:01,
 *   enqueue "continue" 10:00:05.200 (typed while Claude worked),
 *   popAll "continue" 10:00:20 (Delete: Up pulled it, nothing was typed back),
 *   assistant "done" 10:00:50,
 *   user "continue" 10:05:00 (the same words sent again, Claude idle),
 *   assistant "continuing as asked" 10:05:10.
 *
 * appd takes the pulled copy out at the popAll, so its cold read draws the 10:05
 * record as the message it is. An appd that ignored popAll swallowed that record as
 * the echo of the old copy, which then stayed in the list marked queued — the only
 * place the words were drawn, so withQueued must not drop it either.
 */
class QueuedSentAfterDeleteTest {

    private val json = Json { ignoreUnknownKeys = true }

    // appd's own cold read of the records above: readTranscript(path, {}).
    private val cold = json.decodeFromString<TranscriptPage>(
        """{"events":[{"seq":1,"kind":"user","ts":1796119200,"sidechain":false,"text":"start"},{"seq":2,"kind":"assistant","ts":1796119201,"sidechain":false,"text":"working"},{"seq":3,"kind":"assistant","ts":1796119250,"sidechain":false,"text":"done"},{"seq":4,"kind":"user","ts":1796119500,"sidechain":false,"text":"continue"},{"seq":5,"kind":"assistant","ts":1796119510,"sidechain":false,"text":"continuing as asked"}],"deliveredQueued":[]}""",
    )

    @Test
    fun `a message sent again after its queued copy was deleted is drawn once, as sent, where it was sent`() {
        val shown = QueuedEdits.withQueued(cold.events, CcQueue(certain = true))
        val said = shown.filter { it.kind == "user" && it.text == "continue" }
        assertEquals(listOf(1796119500L to false), said.map { it.ts to it.queued }, "drawn as $said")
        assertEquals("continuing as asked", shown.last().text, "the message is drawn below the answer to it")
    }

    // The same records read by an appd that ignored popAll.
    private val coldFromAnOlderDaemon = json.decodeFromString<TranscriptPage>(
        """{"events":[{"seq":1,"kind":"user","ts":1796119200,"sidechain":false,"text":"start"},{"seq":2,"kind":"assistant","ts":1796119201,"sidechain":false,"text":"working"},{"seq":3,"kind":"assistant","ts":1796119250,"sidechain":false,"text":"done"},{"seq":4,"kind":"assistant","ts":1796119510,"sidechain":false,"text":"continuing as asked"},{"seq":5,"kind":"user","ts":1796119205,"sidechain":false,"text":"continue","queued":true}],"deliveredQueued":[]}""",
    )

    @Test
    fun `from an appd that ignored popAll, the message sent again is still drawn on a cold read`() {
        val shown = QueuedEdits.withQueued(coldFromAnOlderDaemon.events, CcQueue(certain = true))
        assertEquals(
            1, shown.count { it.kind == "user" && it.text == "continue" },
            "the message sent at 10:05 is drawn ${shown.count { it.kind == "user" && it.text == "continue" }} times",
        )
    }
}
