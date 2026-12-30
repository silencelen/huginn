package com.silencelen.huginn

import com.silencelen.huginn.data.Message
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.ChatStops
import com.silencelen.huginn.ui.TranscriptGroups
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A message that is stopped before Claude Code has written anything down: its words are only in the server's own record of the chat. */
class ChatFirstStopTest {
    private fun user(seq: Int, ts: Long, text: String) = TranscriptEvent(seq = seq, kind = "user", ts = ts, text = text)
    private fun asked(ts: Long, text: String) = Message(type = "user", text = text, ts = ts)
    private fun answer(ts: Long, text: String) = Message(type = "assistant", text = text, ts = ts)
    private fun result(ts: Long) = Message(type = "result", ts = ts)
    private fun failed(ts: Long, text: String = "cancelled") = Message(type = "error", text = text, ts = ts)
    private fun words(events: List<TranscriptEvent>) = events.map { "${it.kind}: ${it.text}" }
    private fun shown(events: List<TranscriptEvent>, record: List<Message>, sending: String? = null) = words(ChatStops.withStops(events, record, whole = true, sending = sending))

    @Test
    fun `the first message stays and says that it was stopped`() {
        assertEquals(listOf("user: pears", "system: You stopped this"), shown(emptyList(), listOf(asked(100, "pears"), failed(101))))
        assertEquals(
            listOf("user: pears", "system: You stopped this", "user: pears", "system: You stopped this"),
            shown(emptyList(), listOf(asked(100, "pears"), failed(100), asked(100, "pears"), failed(101))),
            "twice, and the second within the same second",
        )
    }

    @Test
    fun `it stays when the chat goes on`() {
        val record = listOf(asked(100, "pears"), failed(101), asked(103, "apples"), failed(104), asked(120, "plums"), answer(125, "Plums."), result(125))
        val page = listOf(user(1, 121, "plums"), TranscriptEvent(seq = 2, kind = "assistant", ts = 125, text = "Plums."))
        val out = ChatStops.withStops(page, record, whole = true)
        assertEquals(listOf("user: pears", "system: You stopped this", "user: apples", "system: You stopped this", "user: plums", "assistant: Plums."), words(out))
        val keys = TranscriptGroups.keys(TranscriptGroups.group(out))
        assertTrue(keys.none { '#' in it }, "$keys")
        assertEquals(page, ChatStops.withStops(page, record), "with an earlier page there, nothing of it is said here")
    }

    @Test
    fun `one in the middle that left nothing in the transcript has its words too`() {
        val record = listOf(asked(100, "a"), answer(105, "A."), result(105), asked(110, "b"), failed(110))
        val page = listOf(user(1, 100, "a"), TranscriptEvent(seq = 2, kind = "assistant", ts = 105, text = "A."))
        assertEquals(listOf("user: a", "assistant: A.", "user: b", "system: You stopped this"), words(ChatStops.withStops(page, record)))
        // Written in other words there, as a page that was sent along is: it is not said twice.
        assertEquals(listOf("user: a", "assistant: A.", "user: b, and a page", "system: You stopped this"), words(ChatStops.withStops(page + user(3, 110, "b, and a page"), record)))
    }

    @Test
    fun `one that failed has its words and the reason, and one on its way stands there once`() {
        assertEquals(listOf("user: pears", "system: no such model"), shown(emptyList(), listOf(asked(100, "pears"), failed(101, "no such model"))))
        assertEquals(emptyList(), shown(emptyList(), listOf(asked(100, "pears")), sending = "pears"))
        assertEquals(listOf("user: pears"), shown(emptyList(), listOf(asked(100, "pears"))), "opened anew while it runs")
        assertEquals(emptyList(), words(ChatStops.withStops(emptyList(), listOf(asked(100, "pears"), failed(101)))), "of a chat whose transcript is gone nothing is made up")
        assertTrue(ChatStops.over(listOf(asked(100, "pears"), failed(101)), "pears"))
        assertFalse(ChatStops.over(listOf(asked(100, "pears"), failed(101), asked(102, "pears")), "pears"), "the second one is still on its way")
    }

    @Test
    fun `what waited behind it and was not sent is said, too`() {
        val note = Message(type = "system", text = "A message you sent was not delivered: apples", ts = 101)
        assertEquals(
            listOf("user: pears", "system: A message you sent was not delivered: apples", "system: You stopped this"),
            shown(emptyList(), listOf(asked(100, "pears"), note, failed(101))),
        )
    }

    @Test
    fun `a page that is the record says it in words before the record is read again`() {
        val page = listOf(user(1, 100, "pears"), TranscriptEvent(seq = 2, kind = "system", ts = 101, text = "cancelled"))
        assertEquals(listOf("user: pears", "system: You stopped this"), shown(page, listOf(asked(100, "pears"))))
        assertEquals(listOf("user: pears", "system: You stopped this"), shown(page, listOf(asked(100, "pears"), failed(101))))
    }

    @Test
    fun `where only what waits is on the page yet, it waits behind the first message`() {
        val waits = TranscriptEvent(seq = 1, kind = "user", ts = 102, text = "apples", queued = true, pendingId = "p1")
        assertEquals(listOf("user: pears", "user: apples"), shown(listOf(waits), listOf(asked(100, "pears"))))
        assertEquals(listOf("user: apples"), shown(listOf(waits), listOf(asked(100, "pears")), sending = "pears"), "which the view shows by itself while it is on its way")
        assertEquals(listOf("user: apples"), words(ChatStops.withStops(listOf(waits), listOf(asked(100, "pears")))), "nothing is made up where there is an earlier page")
    }
}
