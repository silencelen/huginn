package com.silencelen.huginn

import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.TranscriptGroups
import kotlin.test.Test
import kotlin.test.assertEquals

/** Two calls at once, and then one after the other without a word between them. The server names no call beside an output that comes later. */
class OutputsAfterTwoCallsTest {
    private fun call(seq: Int, input: String) = TranscriptEvent(seq = seq, kind = "tool", name = "Bash", ts = 100, input = input)
    private fun output(seq: Int, result: String) = TranscriptEvent(seq = seq, kind = "tool_result", ts = 101, result = result, ok = true)

    @Test
    fun `the calls after them have their own output again`() {
        val live = listOf(call(1, "a"), call(2, "b"), output(3, "A"), output(4, "B"), call(5, "c"), output(6, "C"), call(7, "d"), output(8, "D"))
        val shown = TranscriptGroups.group(live).map { (it as TranscriptGroups.Row.Single).event }.map { "${it.input} -> ${it.result}" }
        assertEquals(listOf("c -> C", "d -> D"), shown.takeLast(2))
    }
}
