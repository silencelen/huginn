package com.silencelen.huginn

import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.PromptGate
import com.silencelen.huginn.ui.QuestionDraft
import com.silencelen.huginn.ui.QuestionDraftBook
import com.silencelen.huginn.ui.QueuedEdits
import com.silencelen.huginn.ui.WorkSummary
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** What needs somebody comes before what has just happened. */
class WhatNeedsYouTest {
    private fun bash(command: String, since: Long, print: String = "f$since") =
        SessionQuestion(id = "q$since", kind = "permission", toolName = "Bash", since = since, fingerprint = print, bound = true, input = buildJsonObject { put("command", JsonPrimitive(command)) })

    @Test
    fun `over a question nothing has just finished`() {
        for (working in listOf(true, false)) for (agents in 0..2)
            assertEquals("Waiting for your answer", WorkSummary.sentence("Thinking…", working, emptyList(), agents, live = working, asks = true))
        assertEquals("Just finished", WorkSummary.sentence(null, false, emptyList(), 0, live = false))
    }

    @Test
    fun `the row says the question that came first`() {
        assertNull(PromptGate.rowLine(emptyList()))
        assertEquals("Bash: npm run build && rsync", PromptGate.rowLine(listOf(bash("npm run build &&\n   rsync", 5))))
        assertEquals("1 of 2: Bash: ls", PromptGate.rowLine(listOf(bash("rm x", 9), bash("ls", 3))))
        assertEquals("Bash: ls ⟨U+202E⟩x", PromptGate.rowLine(listOf(bash("ls \u202Ex", 3))))
    }

    @Test
    fun `another question under the same id has nothing of the old one`() {
        val (a, b) = bash("ls", 1, "one") to bash("rm", 1, "two")
        assertEquals(a.id, b.id)
        assertNotEquals(a.cardKey, b.cardKey)
        val book = QuestionDraftBook()
        book.set(a.cardKey, QuestionDraft.of(a).copy(noOpen = true, words = "no"))
        assertNull(book.drafts.value[b.cardKey])
        book.clear(a.id)
        assertEquals(emptyMap(), book.drafts.value)
    }

    @Test
    fun `words that are taken back stand before what is in the field`() {
        assertEquals("a", QueuedEdits.intoField("a", null))
        assertEquals("a", QueuedEdits.intoField("a", "  "))
        assertEquals("a\n\nb", QueuedEdits.intoField("a", "b"))
        assertEquals("a", QueuedEdits.intoField("a", "a"), "already there")
    }
}
