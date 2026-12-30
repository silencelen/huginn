package com.silencelen.huginn

import com.silencelen.huginn.data.PinBook
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.Interrupts
import com.silencelen.huginn.ui.appendDictation
import com.silencelen.huginn.ui.errorTextFor
import com.silencelen.huginn.ui.foldBack
import com.silencelen.huginn.ui.gatedClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An Interrupt never says no to a question. NOTE this module is on org.junit: `assertEquals(message, expected, actual)`. */
class InterruptAsksTest {
    private val pressed = mutableListOf<String>()
    private val told = mutableListOf<String>()
    /** The server: whether a question waits there, and whether it looks for one before it presses. */
    private var waits = false
    private var older = false
    private var known = false

    private fun TestScope.interrupts(): Interrupts {
        val transport = OrderedTransport(StandardTestDispatcher(testScheduler), "a-token") { request ->
            val body = (request.body as? TextContent)?.text ?: request.body.toString()
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            if (!older && waits && "unlessAsking" in body) respond("""{"reason":"asking","error":"'orchard' waits for an answer. Nothing was pressed."}""", HttpStatusCode.Conflict, json)
            else { pressed += body; respond("""{"delivered":true}""", HttpStatusCode.OK, json) }
        }
        val client = gatedClient({ "https://192.0.2.7:8787" }, { "a-token" }, { "" }, MutableStateFlow(true), transport, PinBook(), transport.dispatcher)
        return Interrupts(backgroundScope, { client }, { known }, { told += it }, { told += errorTextFor(it) })
    }

    @Test
    fun `it stops a session at work`() = runTest {
        val i = interrupts(); i.presses("orchard"); runCurrent()
        assertEquals(listOf("""{"keys":["Escape"],"unlessAsking":true}"""), pressed); assertEquals(listOf("Sent Esc to orchard"), told); assertNull(i.asking.value)
    }

    @Test
    fun `a question that has just come up is told of, and nothing is pressed`() = runTest {
        waits = true
        val i = interrupts(); i.presses("orchard"); runCurrent()
        assertEquals(emptyList<String>(), pressed); assertEquals(emptyList<String>(), told); assertEquals("orchard", i.asking.value)
        i.leaves(); runCurrent(); assertEquals(emptyList<String>(), pressed); assertNull(i.asking.value)
        i.presses("orchard"); runCurrent(); i.anyway("orchard"); runCurrent()
        assertEquals("one more press, called that, stops it all the same", listOf("""{"keys":["Escape"]}"""), pressed); assertNull(i.asking.value)
    }

    @Test
    fun `with an older server what this phone knows comes first, and else it is as it was`() = runTest {
        older = true; waits = true; known = true
        val i = interrupts(); i.presses("orchard"); runCurrent()
        assertEquals(emptyList<String>(), pressed); assertEquals("orchard", i.asking.value)
        i.leaves(); known = false; i.presses("orchard"); runCurrent()
        assertEquals(1, pressed.size); assertNull(i.asking.value)
    }

    @Test
    fun `it knows of a question from the list, from the conversation and from the pane`() {
        assertFalse(Interrupts.known(null, null, null))
        assertFalse(Interrupts.known(Session(name = "orchard", state = "running"), TranscriptPage(state = "running"), Screen()))
        assertTrue(Interrupts.known(Session(name = "orchard", state = "attention"), null, null))
        assertTrue(Interrupts.known(Session(name = "orchard", state = "running"), TranscriptPage(state = "attention"), null))
        assertTrue(Interrupts.known(Session(name = "orchard", state = "running"), null, Screen(questions = listOf(SessionQuestion(id = "q", kind = "permission", bound = true)))))
    }

    /** What somebody has typed stays theirs beside a message that comes back and beside dictated words. */
    @Test
    fun `not a space and not a line of a draft is lost`() {
        for (typed in listOf("and ", "and\n", " and", "\nand", " ", "\n", "and")) {
            assertTrue("[$typed]", foldBack(typed, "the message").startsWith(typed)); assertTrue("[$typed]", appendDictation(typed, "heard").startsWith(typed))
        }
        assertEquals("first\nsecond", appendDictation("first\n", " second ")); assertEquals("first second", appendDictation("first", "second")); assertEquals("second", appendDictation("", "second"))
    }
}
