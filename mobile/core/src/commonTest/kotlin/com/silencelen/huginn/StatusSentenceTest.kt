package com.silencelen.huginn

import com.silencelen.huginn.data.BgTask
import com.silencelen.huginn.ui.WorkSummary
import kotlin.test.Test
import kotlin.test.assertEquals

/** The status bar above the composer says ONE sentence; this is which one. */
class StatusSentenceTest {

    private val shell = BgTask(id = "b1", command = "make build", forSeconds = 90)

    @Test
    fun `a running turn says the spinner's own words`() {
        assertEquals(
            "Crafting response…",
            WorkSummary.sentence("Crafting response…", working = true, tasks = emptyList(), bgAgents = 4, live = true),
        )
    }

    @Test
    fun `a turn with no spinner row yet says working`() {
        assertEquals("Working", WorkSummary.sentence(null, working = true, tasks = emptyList(), bgAgents = 0, live = true))
    }

    @Test
    fun `background agents alone are one sentence with the count in it`() {
        assertEquals(
            "Waiting for 4 background agents to finish",
            WorkSummary.sentence(null, working = false, tasks = emptyList(), bgAgents = 4, live = true),
        )
        assertEquals(
            "Waiting for 1 background agent to finish",
            WorkSummary.sentence(null, working = false, tasks = emptyList(), bgAgents = 1, live = true),
        )
    }

    @Test
    fun `tasks only is a short background line with no command in it`() {
        val s = WorkSummary.sentence(null, working = false, tasks = listOf(shell), bgAgents = 0, live = true)
        assertEquals("Background work", s)
    }

    @Test
    fun `a spinner left over after the turn ended is not believed`() {
        assertEquals("Just finished", WorkSummary.sentence("Crafting response…", working = false, tasks = emptyList(), bgAgents = 0, live = false))
    }

    @Test
    fun `nothing running and lingering says just finished`() {
        assertEquals("Just finished", WorkSummary.sentence(null, working = false, tasks = emptyList(), bgAgents = 0, live = false))
    }
}
