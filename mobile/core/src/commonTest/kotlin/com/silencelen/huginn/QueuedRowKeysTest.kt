package com.silencelen.huginn

import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.TranscriptGroups
import kotlin.test.Test
import kotlin.test.assertEquals

/** A list keeps a row, with all that somebody does in it, for as long as it has the same key. */
class QueuedRowKeysTest {
    private fun said(seq: Int) = TranscriptEvent(seq = seq, kind = "user", text = "Said $seq")
    private fun waits(seq: Int, id: String) = TranscriptEvent(seq = seq, kind = "user", text = "Waits", queued = true, pendingId = id)
    private fun keys(vararg events: TranscriptEvent) = TranscriptGroups.keys(TranscriptGroups.group(events.toList()))

    @Test
    fun `a message that waits in a chat is the same row whatever its number is`() {
        val before = keys(said(1), said(2), waits(3, "a"), waits(4, "b"))
        val after = keys(said(1), said(2), said(3), said(4), waits(5, "a"), waits(6, "b"))
        assertEquals(before.takeLast(2), after.takeLast(2))
        assertEquals(before.take(2), after.take(2))
        assertEquals(6, after.toSet().size)
    }

    @Test
    fun `a session's has a number of its own, by which it is known`() {
        assertEquals(listOf("s1", "s-1000000007"), keys(said(1), waits(-1_000_000_007, "a")))
    }
}
