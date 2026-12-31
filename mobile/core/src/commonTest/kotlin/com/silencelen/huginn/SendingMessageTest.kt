package com.silencelen.huginn

import com.silencelen.huginn.data.SendingMessage
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A message just sent stands in the chat until the chat's own page has it, and never beside that. */
class SendingMessageTest {
    private fun page(vararg said: Pair<Long?, String>, kind: String = "user") = TranscriptPage(events = said.mapIndexed { n, (ts, text) -> TranscriptEvent(seq = n + 1, kind = kind, ts = ts, text = text) })

    @Test
    fun `it is there until the page has it`() {
        val was = page(10L to "Hello")
        val sent = SendingMessage.of("c", "Go on", was)
        assertFalse(sent.arrived(was))
        assertFalse(sent.arrived(null), "the page is being read anew")
        assertTrue(sent.arrived(page(10L to "Hello", 20L to "Go on")))
    }

    /** "Go on" was said before: that one is not this one. */
    @Test
    fun `the same words from before are not it`() {
        val was = page(10L to "Go on", 11L to "Go on")
        val sent = SendingMessage.of("c", "Go on", was)
        assertFalse(sent.arrived(was))
        assertTrue(sent.arrived(page(10L to "Go on", 11L to "Go on", 30L to "Go on")))
        assertTrue(sent.arrived(page(30L to "Go on")), "the page begins later by now and has as many of them as before, or fewer")
        assertTrue(SendingMessage.of("c", "Go on", page(null to "Go on")).arrived(page(null to "Go on", null to "Go on")), "a server that sends no times")
    }

    @Test
    fun `a page of notes that rides with it is a frame round it`() =
        assertTrue(SendingMessage.of("c", " Look at this \n", page()).arrived(page(5L to "[notes]\nLook at this\n[end]")))

    @Test
    fun `only what a person has said counts`() =
        assertFalse(SendingMessage.of("c", "Go on", page(1L to "Hello")).arrived(page(9L to "Go on", kind = "text")))

    /** The server gives a slash command as one, and what it stands for after it. */
    @Test
    fun `a slash command is there as a command`() {
        val sent = SendingMessage.of("c", "/review the last commit", page(1L to "Hello"))
        assertTrue(sent.arrived(page(9L to "/review the last commit", kind = "command")))
        assertFalse(sent.arrived(page(1L to "Hello", 9L to "/review another", kind = "command")))
    }

    @Test
    fun `once no run goes on, a page without it is the end of it`() {
        val sent = SendingMessage.of("c", "Look at the logs", null)
        assertEquals(sent, sent.after(page(3L to "Something else"), running = true))
        assertNull(sent.after(page(3L to "Look at the logs"), running = true))
        assertNull(sent.after(page(3L to "Something else"), running = false))
    }

    @Test
    fun `sent before the chat was read it is there once the page has these words at all`() =
        assertTrue(SendingMessage.of("c", "Hello", null).arrived(page(10L to "Hello")))
}
