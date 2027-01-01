package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Screen
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * A line that has to wait before it can be typed, for a file or for the one before it: what stops meanwhile stops it as well, if it was pressed before it. What was pressed
 * after it does not, and nothing that stopped in another session that had the name.
 */
class LinesInTurnTest {
    private val shell = Screen(lines = listOf("jo@orchard:~$ "), cursorX = 15, cursorY = 0)
    private val ok = HttpStatusCode.OK to """{"ok":true}"""

    /** What was typed, into which session. */
    private val typed = MutableStateFlow(emptyList<String>())

    /** What the server says to a request for a session, by its name and what is asked for. */
    private var says: suspend (name: String, body: String) -> Pair<HttpStatusCode, String> = { _, _ -> ok }
    private var shows = shell
    /** When the session of that name began that the server has now. */
    private var began = 7L
    private val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport("t") { r ->
        val (name, what) = r.url.encodedPath.removePrefix("/v1/sessions/").let { it.substringBefore("/") to it.substringAfter("/", "") }
        val body = r.body.toByteArray().decodeToString()
        if (r.url.encodedPath == "/v1/sessions") return@mockTransport respond("""{"sessions":[{"name":"orchard","attached":false,"windows":1,"createdAt":$began,"activity":2,"state":"idle"}]}""", HttpStatusCode.OK)
        if (r.url.parameters["createdAt"].let { it != null && it != "$began" }) return@mockTransport respond("""{"error":"another one is called that now","reason":"replaced"}""", HttpStatusCode.Conflict)
        if (what == "screen") return@mockTransport respond(Json.encodeToString(Screen.serializer(), shows), HttpStatusCode.OK)
        if (what == "rename") return@mockTransport respond("""{"ok":true,"name":"work"}""", HttpStatusCode.OK)
        if (r.method == HttpMethod.Delete) return@mockTransport respond("""{"ok":true}""", HttpStatusCode.OK)
        val (code, text) = says(name, body)
        if (code == HttpStatusCode.OK) typed.update { it + "$name ${Regex("\"(?:text|keys)\":\\[?\"(.*?)\"").find(body)!!.groupValues[1]}" }
        respond(text, code)
    })
    private val away: suspend (String, String) -> Pair<HttpStatusCode, String> = { _, _ -> throw IOException("away for a moment") }

    private fun test(what: suspend () -> Unit) = runBlocking { withTimeout(20_000) { what() } }

    /** What is said of a press that did not go through, or null. */
    private suspend fun said(press: suspend () -> Unit): String? = runCatching { press() }.exceptionOrNull()?.let { it.message ?: "$it" }

    @Test
    fun `what was pressed after it does not hold it up`() = test {
        val line = client.linesNow("orchard")
        says = away; assertNotNull(said { client.sendKeys("orchard", keys = listOf("Up")) }); says = { _, _ -> ok }
        assertEquals(null, said { client.sendLine("orchard", "ls", shell, pressed = line) })
        assertEquals(listOf("orchard ls"), typed.value)
    }

    @Test
    fun `what was pressed before it does, if it stopped after that`() = test {
        val first = client.linesNow("orchard"); val line = client.linesNow("orchard"); val late = client.linesNow("orchard")
        says = away; assertNotNull(said { client.sendLine("orchard", "cd old", shell, pressed = first) })
        // And a key that comes later and fails as well takes nothing of that away.
        assertNotNull(said { client.sendKeys("orchard", keys = listOf("Up")) }); says = { _, _ -> ok }
        for (one in listOf(line, late)) assertNotNull(said { client.sendLine("orchard", "rm -r *", shell, pressed = one) })
        assertEquals(null, said { client.sendLine("orchard", "ls", shell) }, "whoever presses now has seen all of that")
        assertEquals(listOf("orchard ls"), typed.value)
    }

    /** The first has stopped, and the second with it, which nobody has seen yet as the third is pressed: “cd old” and “rm -r *”. */
    @Test
    fun `what was held up holds up what comes after it`() = test {
        val first = client.linesNow("orchard"); val second = client.linesNow("orchard")
        says = away; assertNotNull(said { client.sendLine("orchard", "mkdir old", shell, pressed = first) }); says = { _, _ -> ok }
        val third = client.linesNow("orchard"); assertNotNull(said { client.sendLine("orchard", "cd old", shell, pressed = second) })
        assertNotNull(said { client.sendLine("orchard", "rm -r *", shell, pressed = third) })
        assertEquals(null, said { client.sendLine("orchard", "ls", shell) })
        assertEquals(listOf("orchard ls"), typed.value)
    }

    @Test
    fun `what had stopped before it was pressed does not`() = test {
        says = away; assertNotNull(said { client.sendKeys("orchard", keys = listOf("Up")) }); says = { _, _ -> ok }
        val line = client.linesNow("orchard")
        assertEquals(null, said { client.sendLine("orchard", "ls", shell, pressed = line) })
    }

    /** In one that was called so before, and has ended. */
    @Test
    fun `nor does what stopped in another session with the name that it has by now`() = test {
        says = away; assertNotNull(said { client.sendKeys("work", keys = listOf("Up")) }); says = { _, _ -> ok }
        val line = client.linesNow("play"); client.renameSession("play", "work")
        assertEquals(null, said { client.sendLine("work", "ls", shell, pressed = line) })
        assertEquals(null, said { client.sendLine("work", "pwd", shell) })
        assertEquals(listOf("work ls", "work pwd"), typed.value)
    }

    /** The text of the first one is there, and its Enter got lost as the session was renamed. Anything behind it would be one command with it. */
    @Test
    fun `nothing is typed behind a line at the prompt, whatever the session is called by then`() = test {
        val enter = CompletableDeferred<Unit>(); var lost = false
        says = { _, body ->
            when {
                "\"text\"" in body && "Enter" in body -> HttpStatusCode.Conflict to """{"error":"only a shell is left","reason":"shell"}"""
                "\"text\"" !in body && !lost -> { lost = true; enter.await(); throw IOException("away for a moment") }
                else -> ok
            }
        }
        withContext(Dispatchers.Default) {
            val first = async(start = CoroutineStart.UNDISPATCHED) { said { client.sendLine("play", "rm -r old", shell) } }
            val line = client.linesNow("play"); typed.first { it.isNotEmpty() }
            client.renameSession("play", "work"); enter.complete(Unit); assertNotNull(first.await())
            assertNotNull(said { client.sendLine("work", "ls", shell, pressed = line) })
            shows = Screen(lines = listOf("jo@orchard:~$ rm -r old"), cursorX = 24, cursorY = 0)
            assertNotNull(said { client.sendLine("work", "ls", shell) }, "nor one that is pressed only now")
        }
        assertEquals(listOf("play rm -r old"), typed.value)
    }

    /** A key hangs, its session is ended, and the next one has its name by the time the key is through. */
    @Test
    fun `a line that waited goes into no other session with the name`() = test {
        client.sessions(); val key = CompletableDeferred<Unit>(); says = { _, body -> if ("Up" in body) key.await(); ok }
        withContext(Dispatchers.Default) {
            val first = async(start = CoroutineStart.UNDISPATCHED) { said { client.sendKeys("orchard", keys = listOf("Up")) } }
            val line = async(start = CoroutineStart.UNDISPATCHED) { said { client.sendLine("orchard", "rm -r build", shell) } }
            began = 9; key.complete(Unit); first.await(); assertEquals("another one is called that now", line.await())
        }
        assertEquals(null, said { client.sendLine("orchard", "ls", shell) }, "one that goes at once is for whatever is there")
        assertEquals(listOf("orchard Up", "orchard ls"), typed.value)
    }

    /** Somebody ends a session in which something is stuck, and begins another one with the name. */
    @Test
    fun `the next one with the name does not wait for it`() = test {
        val stuck = CompletableDeferred<Unit>()
        says = { _, _ -> stuck.await(); ok }
        withContext(Dispatchers.Default) {
            val first = async(start = CoroutineStart.UNDISPATCHED) { said { client.sendKeys("orchard", keys = listOf("Up")) } }
            client.killSession("orchard"); says = { _, _ -> ok }
            assertEquals("gone", withTimeoutOrNull(5_000) { client.sendLine("orchard", "ls", shell); "gone" })
            stuck.complete(Unit); first.await()
        }
        assertEquals("orchard ls", typed.value.first())
    }
}
