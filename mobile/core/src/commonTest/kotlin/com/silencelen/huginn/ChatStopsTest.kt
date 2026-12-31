package com.silencelen.huginn

import com.silencelen.huginn.data.ChatDetail
import com.silencelen.huginn.data.Message
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.ChatStops
import com.silencelen.huginn.ui.TranscriptGroups
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A chat's Stop stands in the conversation, quietly, with what Claude had written by then. */
class ChatStopsTest {

    private fun user(seq: Int, ts: Long, text: String, queued: Boolean = false) = TranscriptEvent(seq = seq, kind = "user", ts = ts, text = text, queued = queued)
    private fun said(seq: Int, ts: Long, text: String) = TranscriptEvent(seq = seq, kind = "assistant", ts = ts, text = text)
    private fun asked(ts: Long, text: String) = Message(type = "user", text = text, ts = ts)
    private fun begun(ts: Long, text: String) = Message(type = "assistant", text = text, ts = ts, partial = true)
    private fun stop(ts: Long) = Message(type = "error", text = "cancelled", ts = ts)

    private fun words(events: List<TranscriptEvent>) = events.map { "${it.kind}: ${it.text}" }

    @Test
    fun `what was written of an answer stays and the stop stands under it`() {
        val out = ChatStops.withStops(listOf(user(1, 100, "a slow one")), listOf(asked(100, "a slow one"), begun(107, "One thing after"), stop(107)))
        assertEquals(listOf("user: a slow one", "assistant: One thing after", "system: You stopped this"), words(out))
    }

    @Test
    fun `it stays at its time when the chat goes on`() {
        val out = ChatStops.withStops(
            listOf(user(1, 100, "a"), user(2, 120, "b"), said(3, 125, "B.")),
            listOf(asked(100, "a"), begun(107, "One"), stop(107), asked(120, "b"), Message(type = "assistant", text = "B.", ts = 125)),
        )
        assertEquals(listOf("user: a", "assistant: One", "system: You stopped this", "user: b", "assistant: B."), words(out))
    }

    @Test
    fun `one that is sent in the same second comes after the stop`() {
        val out = ChatStops.withStops(
            listOf(user(1, 107, "a"), user(2, 107, "b")),
            listOf(asked(107, "a"), stop(107), asked(107, "b")),
        )
        assertEquals(listOf("user: a", "system: You stopped this", "user: b"), words(out))
    }

    @Test
    fun `an answer that was through in that moment is not said twice`() {
        val out = ChatStops.withStops(
            listOf(user(1, 100, "a"), said(2, 107, "All of it, to the end.")),
            listOf(asked(100, "a"), begun(107, "All of it"), stop(107)),
        )
        assertEquals(listOf("user: a", "assistant: All of it, to the end.", "system: You stopped this"), words(out))
    }

    @Test
    fun `where Claude Code says it itself it is said once`() {
        val line = user(2, 107, "[Request interrupted by user]")
        val out = ChatStops.withStops(listOf(user(1, 100, "a"), line), listOf(asked(100, "a"), begun(107, "One"), stop(107)))
        assertEquals(listOf("user: a", "assistant: One", "user: [Request interrupted by user]"), words(out))
        assertTrue(ChatStops.isInterruption(line))
        assertFalse(ChatStops.isInterruption(said(1, 1, "[Request interrupted by user]")), "somebody may quote it")
    }

    @Test
    fun `the notes on what was not sent and the messages that wait come after it`() {
        val note = TranscriptEvent(seq = 2, kind = "system", ts = 107, text = "A message you sent was not delivered")
        val out = ChatStops.withStops(listOf(user(1, 100, "a"), note, user(3, 103, "later", queued = true)), listOf(asked(100, "a"), stop(107)))
        assertEquals(listOf("user: a", "system: You stopped this", "system: A message you sent was not delivered", "user: later"), words(out))
    }

    @Test
    fun `a chat on another computer has it already and says it in the same words`() {
        val own = TranscriptEvent(seq = 2, kind = "system", ts = 107, text = "cancelled")
        val out = ChatStops.withStops(listOf(user(1, 100, "a"), own), listOf(asked(100, "a"), stop(107)))
        assertEquals(listOf("user: a", "system: You stopped this"), words(out))
        assertEquals(2, out[1].seq)
    }

    @Test
    fun `at a Round's time limit nobody is said to have stopped it`() {
        val out = ChatStops.withStops(listOf(user(1, 100, "a")), listOf(asked(100, "a"), stop(107)), round = true)
        assertEquals("This run was stopped", out.last().text)
    }

    @Test
    fun `a stop before the page and a failure are left alone`() {
        val page = listOf(user(1, 100, "a"))
        assertEquals(page, ChatStops.withStops(page, listOf(stop(50))))
        assertSame(page, ChatStops.withStops(page, listOf(Message(type = "error", text = "API Error: 529 overloaded", ts = 107))))
        assertEquals(emptyList(), ChatStops.withStops(emptyList(), listOf(stop(107))))
    }

    @Test
    fun `every row keeps its key from one page to the next`() {
        val record = (1..400L).flatMap { listOf(asked(it * 10, "q$it"), begun(it * 10 + 1, "p$it"), stop(it * 10 + 1)) }
        val page = (1..400).map { user(it, it * 10L, "q$it") }
        val once = TranscriptGroups.keys(TranscriptGroups.group(ChatStops.withStops(page, record)))
        assertEquals(1200, once.toSet().size)
        assertTrue(once.none { '#' in it }, "two rows would have had one key")
        val later = TranscriptGroups.keys(TranscriptGroups.group(ChatStops.withStops(page + user(401, 9_000, "more"), record + asked(9_000, "more"))))
        assertEquals(once, later.dropLast(1))
    }

    /** The server puts the page before the words, in a frame. The view shows the words alone, and only once. */
    @Test
    fun `a message with a page is the one that is on its way and is over when its run failed`() {
        val asked = Message(type = "user", ts = 5, text = "[Scratchpad \"Main\"]\nmilk\nLook at this\n[End scratchpad]\n\nLook at this")
        val failed = Message(type = "error", ts = 9, text = "the model is not there")
        fun shown(vararg record: Message, sending: String?) = ChatStops.conversation(TranscriptPage(), ChatDetail(id = "c", messages = record.toList()), gone = false, sending = sending).map { it.kind }
        assertEquals(listOf(), shown(asked, sending = "Look at this"))
        assertEquals(listOf("user"), shown(asked, sending = null))
        assertFalse(ChatStops.over(listOf(asked), "Look at this"))
        assertTrue(ChatStops.over(listOf(asked, failed), "Look at this"))
        // The end of another message, or of a page without one.
        assertFalse(ChatStops.over(listOf(asked.copy(text = "Do not Look at this"), failed), "Look at this"))
        assertFalse(ChatStops.over(listOf(asked.copy(text = "[Scratchpad \"Main\"]\nmilk\n[End scratchpad]\n\nand Look at this"), failed), "Look at this"))
    }
}
