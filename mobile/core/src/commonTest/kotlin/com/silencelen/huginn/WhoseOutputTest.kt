package com.silencelen.huginn

import com.silencelen.huginn.data.AskData
import com.silencelen.huginn.data.AskQuestion
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.TranscriptGroups
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Outputs that come later and say nothing of whose they are, where the order does not say it either: the page begins in the middle, or an
 * output is missing. Such an output keeps its own row. Under another command it would be read as that one's.
 */
class WhoseOutputTest {
    private fun ev(kind: String, text: String = "x", side: Boolean = false) = TranscriptEvent(seq = 0, kind = kind, text = text, sidechain = side)
    private fun call(input: String, id: String? = null, side: Boolean = false) = TranscriptEvent(seq = 0, kind = "tool", name = "Bash", input = input, toolId = id, sidechain = side)
    private fun ask(id: String? = null) = TranscriptEvent(seq = 0, kind = "tool", name = "AskUserQuestion", input = "ask", toolId = id, ask = AskData(listOf(AskQuestion(question = "Which size?", header = "Size", options = listOf("Small", "Large")))))
    private fun out(result: String, id: String? = null, ok: Boolean = true, side: Boolean = false) = TranscriptEvent(seq = 0, kind = "tool_result", result = result, ok = ok, toolId = id, sidechain = side)

    private fun shown(vararg events: TranscriptEvent, cut: Boolean = false) =
        TranscriptGroups.group(events.mapIndexed { n, e -> e.copy(seq = n + 1) }, cut).flatMap { row ->
            when (row) { is TranscriptGroups.Row.Single -> listOf(row.event); is TranscriptGroups.Row.Subagents -> row.events }
        }.map { e -> when (e.kind) { "tool" -> "${e.input} -> ${e.result}"; "tool_result" -> "output ${e.result}"; else -> e.kind } }

    @Test
    fun `where the page begins in the middle an output may be of a call above it`() {
        // Two calls at once, and the page begins between them.
        assertEquals(listOf("b -> null", "output A"), shown(call("b"), out("A"), cut = true))
        assertEquals(listOf("b -> null", "output A", "output B"), shown(call("b"), out("A"), out("B"), cut = true))
        assertEquals(listOf("b -> null", "output A", "output B", "c -> null", "output C"), shown(call("b"), out("A"), out("B"), call("c"), out("C"), cut = true))
        // A helper's call above it, beside the one of another helper.
        assertEquals(listOf("b -> null", "output A"), shown(call("b", side = true), out("A", side = true), cut = true))
        // A failure is no question's then, and an answer is.
        assertEquals(listOf("ask -> null", "output no such file"), shown(ask(), out("no such file", ok = false), cut = true))
        val answer = "The user answered: \"Which size?\"=\"Small\". Read the answers carefully"
        assertEquals(listOf("ask -> $answer"), shown(ask(), out(answer), cut = true))
    }

    @Test
    fun `once Claude or the person has said something the order says it again`() {
        for (word in listOf("assistant", "thinking", "user"))
            assertEquals(listOf("b -> null", "output A", word, "c -> C", "d -> D"), shown(call("b"), out("A"), ev(word), call("c"), out("C"), call("d"), out("D"), cut = true), word)
        // What waits in the queue is not said yet, and a helper's words are not Claude's.
        assertEquals(listOf("user", "b -> null", "output A"), shown(ev("user").copy(queued = true), call("b"), out("A"), cut = true))
        assertEquals(listOf("assistant", "b -> null", "output A"), shown(ev("assistant", side = true), call("b"), out("A"), cut = true))
        assertEquals(listOf("user", "b -> B"), shown(ev("user"), call("b"), out("B")), "and in a conversation that is all there")
    }

    @Test
    fun `more outputs than calls that wait are put into none`() {
        // One answer with a call, words, and another call: the first one's output is no longer waited for, and comes.
        assertEquals(listOf("user", "a -> null", "assistant", "b -> null", "output A", "output B"), shown(ev("user"), call("a"), ev("assistant"), call("b"), out("A"), out("B")))
        assertEquals(
            listOf("user", "a -> null", "assistant", "b -> null", "output A", "output B", "c -> C"),
            shown(ev("user"), call("a"), ev("assistant"), call("b"), out("A"), out("B"), call("c"), out("C")), "and the next has its own again",
        )
        // Two helpers, and only one of the calls is there.
        assertEquals(listOf("user", "b -> null", "output A", "assistant", "output B"), shown(ev("user"), call("b", side = true), out("A", side = true), ev("assistant", side = true), out("B", side = true)))
        // The conversation's own output is not one of a helper's.
        assertEquals(listOf("user", "t -> T", "b -> B"), shown(ev("user"), call("t"), call("b", side = true), out("B", side = true), out("T")))
    }

    @Test
    fun `a missing output leaves the ones after it on their own until somebody speaks`() {
        assertEquals(listOf("user", "a -> null", "b -> null", "output B", "c -> null", "output C"), shown(ev("user"), call("a"), call("b"), out("B"), call("c"), out("C")))
        assertEquals(listOf("user", "a -> null", "b -> null", "output B", "assistant", "c -> C"), shown(ev("user"), call("a"), call("b"), out("B"), ev("assistant"), call("c"), out("C")))
    }

    @Test
    fun `a failure is the question's only where nothing else waits`() {
        assertEquals(listOf("user", "a -> null", "ask -> null", "output no such file"), shown(ev("user"), call("a"), ask(), out("no such file", ok = false)))
        assertEquals(listOf("user", "a -> null", "assistant", "ask -> refused"), shown(ev("user"), call("a"), ev("assistant"), ask(), out("refused", ok = false)))
        // By the ids, where there are any, whatever waits.
        assertEquals(listOf("ask -> null", "output no such file"), shown(ask("q"), out("no such file", "a", ok = false)))
        assertEquals(listOf("a -> no such file", "ask -> refused"), shown(call("a", "a"), ask("q"), out("refused", "q", ok = false), out("no such file", "a", ok = false)))
        assertEquals(listOf("ask -> null", "output The user answered: \"Which size?\"=\"Small\""), shown(ask("q"), out("The user answered: \"Which size?\"=\"Small\"", "other")))
    }

    @Test
    fun `by its id an output finds its call in a page that begins in the middle, too`() {
        assertEquals(listOf("b -> B", "output A"), shown(call("b", "b"), out("A", "a"), out("B", "b"), cut = true))
    }

    @Test
    fun `a page says itself that it begins in the middle`() {
        assertEquals(listOf(false, true, true, true), listOf(TranscriptPage(), TranscriptPage(windowStart = 7), TranscriptPage(truncated = true), TranscriptPage(transcriptTruncated = true)).map { it.cut })
    }
}
