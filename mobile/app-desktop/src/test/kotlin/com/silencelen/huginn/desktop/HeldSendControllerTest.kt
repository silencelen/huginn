package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.data.ServerClock
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.QuestionEnd
import com.silencelen.huginn.ui.QueuedDraftBook
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a session's controller tells the book of the messages the server holds. */
class HeldSendControllerTest {
    private val book = QueuedDraftBook()

    private fun controller(scope: CoroutineScope, keys: () -> String, typing: () -> String): SessionController {
        val client = HuginnClient({ "http://h" }, { "t" }, transport = mockTransport { request ->
            respond(if ("/typing" in request.url.toString()) typing() else keys(), HttpStatusCode.OK, headersOf("Content-Type", listOf("application/json")))
        })
        return SessionController(client = client, name = "jotter", presence = Presence(), lease = PaneLeaseHolder(client, scope), meta = com.silencelen.huginn.data.SessionMetaSaver(scope = scope, save = { _, _, _ -> com.silencelen.huginn.data.SessionMeta() }),
            appScope = scope, queued = book)
    }

    @Test
    fun `a message sent while a question waits is kept until the server has let it go`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var typing = """{"queued":1,"blockedBy":"attention"}"""
        val c = controller(scope, { """{"ok":true,"queued":1,"position":1,"delivered":false,"blockedBy":"attention","sendId":"aaaaaaaaaaaa"}""" }) { typing }
        c.sendLineNow("water the orchard")
        assertEquals(listOf("water the orchard"), book.waiting("jotter"))
        c.pollQueueOnce()
        assertEquals(listOf("water the orchard"), book.waiting("jotter"))
        typing = "not json at all"
        c.pollQueueOnce()
        assertEquals(listOf("water the orchard"), book.waiting("jotter"), "no answer is not \"delivered\"")
        typing = """{"queued":0}"""
        c.pollQueueOnce()
        assertEquals(emptyList(), book.waiting("jotter"))
        scope.cancel()
    }

    @Test
    fun `one that arrived, and one of an older server, are not kept`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var keys = """{"ok":true,"queued":0,"delivered":true,"sendId":"aaaaaaaaaaaa"}"""
        val c = controller(scope, { keys }) { """{"queued":1}""" }
        c.sendLineNow("one")
        keys = """{"ok":true,"queued":1,"delivered":false}"""
        c.sendLineNow("two")
        assertEquals(emptyList(), book.waiting("jotter"))
        // The same way with an answer that says "held": it is that answer which decides, and not that nobody asked the book.
        keys = """{"ok":true,"queued":1,"delivered":false,"blockedBy":"attention","sendId":"bbbbbbbbbbbb"}"""
        c.sendLineNow("three")
        assertEquals(listOf("three"), book.waiting("jotter"))
        scope.cancel()
    }

    private fun asks(until: Long) = SessionQuestion(id = "p1", kind = "permission", toolName = "Bash", fingerprint = "f1", bound = true, waitsUntil = until,
        input = buildJsonObject { put("command", JsonPrimitive("npm run build")) })

    private suspend fun SessionController.answers(q: SessionQuestion) {
        answerQuestion(q, buildJsonObject { put("behavior", JsonPrimitive("allow")) })
        withContext(Dispatchers.Default) { withTimeout(20_000) { answering.first { !it } } }
    }

    @Test
    fun `an answer that comes too late says so`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val gone = """{"ok":false,"reason":"gone","error":"that question is over"}"""
        val c = controller(scope, { gone }) { gone }
        val q = asks(until = ServerClock.app.nowMs() - 1_000)
        c.seesQuestion(q)
        c.answers(q)
        assertEquals(QuestionEnd.How.LATE, c.questionEnds.value.end?.how)
        assertEquals(q.cardKey, c.questionEnds.value.end?.key)
        // The list may hold it for a moment longer, and is empty then: it says the same.
        c.seesQuestion(q)
        c.seesQuestion(null)
        assertEquals(QuestionEnd.How.LATE, c.questionEnds.value.end?.how)
        // One with time enough left went for another reason, and nothing is said of time.
        val other = asks(until = ServerClock.app.nowMs() + 60_000).copy(id = "p2", fingerprint = "f2")
        c.seesQuestion(other)
        c.answers(other)
        assertEquals(null, c.questionEnds.value.end)
        scope.cancel()
    }

    /** Another device was faster in the last seconds. The server says so, and by the clock alone it is called too late: that Claude went on without an answer is not so. */
    @Test
    fun `an answer that came second is not called too late`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val second = """{"ok":false,"reason":"gone","error":"that question has already been answered"}"""
        val c = controller(scope, { second }) { second }
        val q = asks(until = ServerClock.app.nowMs() + 2_000)
        c.seesQuestion(q)
        c.answers(q)
        assertEquals(null, c.questionEnds.value.end?.how)
        scope.cancel()
    }
}
