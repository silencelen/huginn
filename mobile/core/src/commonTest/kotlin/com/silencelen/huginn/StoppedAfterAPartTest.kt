package com.silencelen.huginn

import com.silencelen.huginn.data.Message
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.ChatStops
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A Stop in the middle of a message, with parts of that finished by then: Claude Code writes none of it down. Only what was unfinished was taken from the chat's record, and a text with a call after
 * it that was still being written was nowhere.
 */
class StoppedAfterAPartTest {
    private fun rows(vararg of: Pair<String, String>) = of.mapIndexed { i, (kind, text) -> TranscriptEvent(seq = i + 1, kind = kind, ts = 100L + i, text = text) }
    private fun record(vararg of: Pair<String, String?>) = of.mapIndexed { i, (type, text) -> Message(type = type.removePrefix("half "), text = text, ts = 100L + i, partial = type.startsWith("half ")) }
    private fun words(events: List<TranscriptEvent>) = events.joinToString("\n") { "${it.kind}: ${it.text}" }
    private val asked = "user" to "When are they ripe?"
    private val stop = "error" to "cancelled"

    @Test fun what_was_finished_by_then_stands_there() {
        assertEquals("user: When are they ripe?\nassistant: I look at the trees.\nsystem: You stopped this", words(ChatStops.withStops(rows(asked), record(asked, "assistant" to "I look at the trees.", stop))))
        assertEquals("user: When are they ripe?\nassistant: I look at the trees.\n\nIn Aug\nsystem: You stopped this",
            words(ChatStops.withStops(rows(asked), record(asked, "assistant" to "I look at the trees.", "tool" to null, "half assistant" to "In Aug", stop))), "in one, and in its order")
    }

    /** They are written down in their order: what is not there is what came last. */
    @Test fun what_the_transcript_has_is_not_said_twice() {
        val page = rows(asked, "assistant" to "I look at the trees.", "tool" to "")
        assertEquals("user: When are they ripe?\nassistant: I look at the trees.\ntool: \nassistant: They are late.\nsystem: You stopped this",
            words(ChatStops.withStops(page, record(asked, "assistant" to "I look at the trees.", "tool" to null, "assistant" to "They are late.", stop))))
        assertEquals("user: When are they ripe?\nassistant: I look at the trees.\ntool: \nsystem: You stopped this",
            words(ChatStops.withStops(page, record(asked, "assistant" to "Something else it has in other words.", "assistant" to "I look at the trees.", "tool" to null, stop))))
    }

    /** The server was restarted, for one. What stands there says why it ends. */
    @Test fun and_what_was_finished_as_it_failed() {
        val why = "error" to "interrupted: huginn-appd restarted while this was running"
        assertEquals("user: When are they ripe?\nassistant: I look at the trees.\nsystem: ${why.second}", words(ChatStops.withStops(rows(asked), record(asked, "assistant" to "I look at the trees.", why))))
        val page = rows(asked, "assistant" to "I look at the trees.")
        assertEquals(words(page), words(ChatStops.withStops(page, record(asked, "assistant" to "I look at the trees.", why))), "all of it is there, and of the failure nothing is added")
    }

    /** A long run, whose last outputs fill the page. What it said before those is further up, and not missing. */
    @Test fun a_page_that_begins_in_the_middle_of_the_answer_gets_nothing_from_further_up() {
        val page = List(3) { TranscriptEvent(seq = it + 1, kind = "tool", ts = 200L + it, text = "") }; val tools = "tool: \ntool: \ntool: \n"
        fun then(vararg more: Message) = words(ChatStops.withStops(page, record(asked, "assistant" to "I look at the trees.") + Message(type = "assistant", text = "In each row.", ts = 200) + more + Message(type = "error", text = "cancelled", ts = 204)))
        assertEquals("${tools}system: You stopped this", then())
        assertEquals("${tools}assistant: They are late.\n\nIn Aug\nsystem: You stopped this", then(Message(type = "assistant", text = "They are late.", ts = 203), Message(type = "assistant", text = "In Aug", ts = 204, partial = true)), "what came after that is")
        assertEquals("${tools}assistant: In Aug\nsystem: You stopped this", then(Message(type = "assistant", text = "In Aug", ts = 200, partial = true)), "and so is what was not finished")
        assertEquals(words(page), words(ChatStops.withStops(page, record(asked, "assistant" to "I look at the trees.") + Message(type = "error", text = "interrupted", ts = 204))), "of a failure nothing is said there, as before")
    }

    @Test fun nothing_of_the_answer_before_it() =
        assertEquals("user: Water them.\nassistant: Done.\nuser: And again.\nsystem: You stopped this", words(ChatStops.withStops(rows("user" to "Water them.", "assistant" to "Done.", "user" to "And again."),
            record("user" to "Water them.", "assistant" to "Done.", "result" to null, "user" to "And again.", stop).mapIndexed { i, m -> m.copy(ts = listOf(100L, 101L, 101L, 102L, 104L)[i]) })))
}
