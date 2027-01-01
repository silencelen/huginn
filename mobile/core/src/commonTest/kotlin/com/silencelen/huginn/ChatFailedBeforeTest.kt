package com.silencelen.huginn

import com.silencelen.huginn.data.Message
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.ChatStops
import com.silencelen.huginn.ui.TranscriptGroups
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * A message whose run failed before Claude Code had written anything down: it could not be started, or the server was started again in that
 * moment. The server has its words and the reason, the transcript neither, and the box was cleared when it went.
 */
class ChatFailedBeforeTest {
    private val restarted = "interrupted: huginn-appd restarted while this was running"
    private fun user(seq: Int, ts: Long, text: String, queued: Boolean = false) = TranscriptEvent(seq = seq, kind = "user", ts = ts, text = text, queued = queued)
    private fun answer(seq: Int, ts: Long, text: String) = TranscriptEvent(seq = seq, kind = "assistant", ts = ts, text = text)
    private fun note(seq: Int, ts: Long, text: String) = TranscriptEvent(seq = seq, kind = "system", ts = ts, text = text)
    private fun asked(ts: Long, text: String) = Message(type = "user", text = text, ts = ts)
    private fun said(ts: Long, text: String, partial: Boolean = false) = Message(type = "assistant", text = text, ts = ts, partial = partial)
    private fun failed(ts: Long, text: String = restarted) = Message(type = "error", text = text, ts = ts)
    private fun words(events: List<TranscriptEvent>) = events.map { "${it.kind}: ${it.text}" }

    private val before = listOf(asked(100, "a"), said(105, "A."), Message(type = "result", ts = 105))
    private val page = listOf(user(1, 100, "a"), answer(2, 105, "A."))
    private val first = listOf("user: a", "assistant: A.")

    @Test
    fun `its words stand in the chat and the reason under them, and stay there when the chat goes on`() {
        val record = before + asked(110, "pears") + failed(113)
        assertEquals(first + listOf("user: pears", "system: $restarted"), words(ChatStops.withStops(page, record)))
        assertEquals(
            first + listOf("user: pears", "system: $restarted", "user: pears", "assistant: P."),
            words(ChatStops.withStops(page + user(3, 120, "pears") + answer(4, 125, "P."), record + asked(120, "pears") + said(125, "P."))),
        )
        assertEquals(first + listOf("user: pears", "system: $restarted", "user: figs"), words(ChatStops.withStops(page + user(3, 114, "figs", queued = true), record)), "what waits comes after it")
    }

    @Test
    fun `a chat that began with one has it at its beginning`() {
        val record = listOf(asked(100, "pears"), failed(100, "could not start claude: ENOENT"), asked(110, "figs"), said(115, "F."))
        val page = listOf(user(1, 110, "figs"), answer(2, 115, "F."))
        assertEquals(listOf("user: pears", "system: could not start claude: ENOENT", "user: figs", "assistant: F."), words(ChatStops.withStops(page, record, whole = true)))
        assertSame(page, ChatStops.withStops(page, record), "with an earlier page there, nothing of it is said here")
    }

    @Test
    fun `where the transcript has all of its turn nothing is added`() {
        for (own in listOf(listOf(user(3, 110, "pears")), listOf(user(3, 111, "pears, and a page")), listOf(user(3, 110, "pears"), answer(4, 112, "P.")))) {
            val all = page + own
            if (own.size == 2) assertSame(all, ChatStops.withStops(all, before + asked(110, "pears") + said(113, "P.", partial = true) + failed(113)))
            // And what was written by then is there with the reason.
            else assertEquals(words(all) + listOf("assistant: P.", "system: $restarted"), words(ChatStops.withStops(all, before + asked(110, "pears") + said(113, "P.", partial = true) + failed(113))))
            assertSame(all, ChatStops.withStops(all, before + asked(110, "pears") + failed(113)))
        }
        // The record itself for a page, as a chat on another computer has it.
        val own = page + user(3, 110, "pears") + note(4, 113, restarted)
        assertSame(own, ChatStops.withStops(own, before + asked(110, "pears") + failed(113)))
    }

    @Test
    fun `several in one second stand there one after the other, each with its reason`() {
        val why = "could not start claude: EACCES"
        // Said twice: as it could not be started, and as it ended.
        val record = before + listOf(asked(110, "pears"), failed(110, why), failed(110, why), asked(110, "figs"), failed(110, why), asked(111, "plums"), failed(111, why))
        val shown = ChatStops.withStops(page, record)
        assertEquals(first + listOf("pears", "figs", "plums").flatMap { listOf("user: $it", "system: $why") }, words(shown))
        assertEquals(shown.size, TranscriptGroups.keys(TranscriptGroups.group(shown)).toSet().size)
    }

    @Test
    fun `a stop and a failure stand side by side`() {
        val record = before + listOf(asked(110, "pears"), failed(111, "cancelled"), asked(112, "figs"), failed(113))
        assertEquals(first + listOf("user: pears", "system: You stopped this", "user: figs", "system: $restarted"), words(ChatStops.withStops(page, record)))
    }
}
