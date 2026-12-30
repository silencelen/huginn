package com.silencelen.huginn

import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.TranscriptGroups
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** A tool's output that comes in a later page than its call goes into the call's row, as it stands there after reopening. */
class LateResultsTest {

    private fun call(seq: Int, input: String, id: String? = null, side: Boolean = false) =
        TranscriptEvent(seq = seq, kind = "tool", name = "Bash", input = input, toolId = id, sidechain = side)
    private fun out(seq: Int, result: String, id: String? = null, ok: Boolean = true, side: Boolean = false) =
        TranscriptEvent(seq = seq, kind = "tool_result", result = result, ok = ok, toolId = id, sidechain = side)
    private fun ev(seq: Int, kind: String, text: String = "x", queued: Boolean = false, side: Boolean = false) =
        TranscriptEvent(seq = seq, kind = kind, text = text, queued = queued, sidechain = side)

    private fun shown(vararg events: TranscriptEvent) = TranscriptGroups.withLateResults(events.toList()).map { e ->
        when (e.kind) { "tool" -> "${e.input} -> ${e.result}"; "tool_result" -> "output ${e.result}"; else -> e.kind }
    }

    @Test
    fun `an output that comes later goes into its call`() {
        val rows = TranscriptGroups.withLateResults(listOf(call(1, "ls"), ev(2, "user", queued = true), out(3, "a.txt", ok = false)))
        assertEquals(listOf(1, 2), rows.map { it.seq }, "the call keeps its place and its key")
        assertEquals("a.txt", rows[0].result)
        assertEquals(false, rows[0].ok)
    }

    @Test
    fun `by its id where there is one, in whatever order they come`() {
        assertEquals(
            listOf("ls -> one", "pwd -> two", "id -> null"),
            shown(call(1, "ls", "a"), call(2, "pwd", "b"), call(3, "id", "c"), out(4, "two", "b"), out(5, "one", "a")),
        )
        // Its call is above what is loaded: another one that waits is not taken for it.
        assertEquals(listOf("ls -> null", "output zzz"), shown(call(1, "ls", "a"), out(2, "zzz", "other")))
        assertEquals(listOf("ls -> null", "output zzz"), shown(call(1, "ls", "a"), out(2, "zzz")), "a call with an id waits for that id")
    }

    @Test
    fun `without ids only where a single call waits`() {
        assertEquals(listOf("ls -> one", "pwd -> two"), shown(call(1, "ls"), out(2, "one"), call(3, "pwd"), out(4, "two")))
        assertEquals(listOf("ls -> null", "pwd -> null", "output two", "output one"), shown(call(1, "ls"), call(2, "pwd"), out(3, "two"), out(4, "one")))
        assertEquals(listOf("output one", "ls -> null"), shown(out(1, "one"), call(2, "ls")))
    }

    @Test
    fun `a call that never came back does not keep the later ones apart`() {
        assertEquals(listOf("ls -> null", "user", "pwd -> two"), shown(call(1, "ls"), ev(2, "user"), call(3, "pwd"), out(4, "two")))
        assertEquals(listOf("ls -> null", "assistant", "pwd -> two"), shown(call(1, "ls"), ev(2, "assistant"), call(3, "pwd"), out(4, "two")))
        // A helper's words are no sign of that, for several of them write at once.
        assertEquals(
            listOf("ls -> null", "assistant", "pwd -> null", "output two"),
            shown(call(1, "ls", side = true), ev(2, "assistant", side = true), call(3, "pwd", side = true), out(4, "two", side = true)),
        )
    }

    @Test
    fun `a helper's output never goes into the conversation's call`() {
        assertEquals(listOf("ls -> null", "output one"), shown(call(1, "ls"), out(2, "one", side = true)))
    }

    @Test
    fun `an output with nothing in it is an output`() {
        assertEquals(listOf("ls -> ", "pwd -> two"), shown(call(1, "ls"), out(2, ""), call(3, "pwd"), out(4, "two")))
        assertEquals(listOf("true -> ", "output again"), shown(call(1, "true", "a").copy(ok = true, result = ""), out(2, "again", "a")), "it has come back already")
    }

    @Test
    fun `a page without any is not gone through`() {
        val page = List(3) { ev(it, "user") }
        assertSame(page, TranscriptGroups.withLateResults(page))
    }
}
