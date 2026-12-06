package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * A refused transcript's empty page is never there before the controller has
 * said WHICH empty it is.
 *
 * The page and that decision are two flows, written one after the other on a
 * worker thread. Written page first, a reader that draws on the page (the
 * window, or [ChatHistoryFirstTest]'s poll) can catch the page with the old
 * decision, "never ran", under a chat whose record says it ran, and draws the
 * brand-new-chat placeholder for a conversation that is gone. The hostile
 * reader here spins on the page and reads the decision the moment it appears.
 */
class ChatGoneDecidedFirstTest {

    private val base = "https://h:1"
    private val id = "11111111-2222-3333-4444-555555555555"

    @Test
    fun `a refused transcript's empty page never shows before its decision`() {
        repeat(ROUNDS) { round ->
            val record = CompletableDeferred<Unit>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val seen = CopyOnWriteArrayList<String>()
            val client = HuginnClient(
                baseUrlProvider = { base },
                tokenProvider = { "t" },
                transport = mockTransport { request ->
                    val p = request.url.toString().removePrefix(base)
                    seen += p
                    val (code, body) = when {
                        p.startsWith("/v1/chats/$id/transcript") ->
                            HttpStatusCode.Conflict to """{"error":"transcript not found for this chat"}"""
                        p == "/v1/chats/$id" -> {
                            record.await()
                            HttpStatusCode.OK to """{"id":"$id","title":"Budget","mode":"ask","turns":3,"running":false}"""
                        }
                        p.startsWith("/v1/models") -> HttpStatusCode.OK to """{"models":[]}"""
                        else -> HttpStatusCode.NotFound to """{"error":"nope"}"""
                    }
                    respond(body, code, headersOf("Content-Type", listOf("application/json")))
                },
            )
            val c = ChatController(client, id, scope)
            try {
                c.start()
                val asked = System.currentTimeMillis() + 3_000
                while (seen.none { it.startsWith("/v1/chats/$id/transcript") } && System.currentTimeMillis() < asked) {
                    Thread.sleep(5)
                }
                Thread.sleep(100)
                // null: the page never came; else the decision read the moment it did.
                val atPage = AtomicReference<Boolean?>(null)
                val reader = thread(name = "page-reader") {
                    val end = System.nanoTime() + 3_000_000_000L
                    while (System.nanoTime() < end) {
                        if (c.page.value != null) {
                            atPage.set(c.messagesGone.value)
                            return@thread
                        }
                        Thread.onSpinWait()
                    }
                }
                record.complete(Unit)
                reader.join()
                assertEquals(
                    true, atPage.get(),
                    "round $round: the empty page was there before it said the messages are gone (null = no page)",
                )
            } finally {
                record.complete(Unit)
                c.close()
                scope.cancel()
            }
        }
    }

    private companion object {
        const val ROUNDS = 20
    }
}
