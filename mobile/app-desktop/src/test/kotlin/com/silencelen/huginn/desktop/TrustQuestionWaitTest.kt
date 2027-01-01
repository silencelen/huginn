package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.SendKeysResult
import com.silencelen.huginn.data.TypingState
import com.silencelen.huginn.ui.SendQueue as SharedQueue
import kotlin.test.Test
import kotlin.test.assertEquals

/** A message that waits while Claude Code asks whether to trust a folder waits for its person, not for the end of a turn. */
class TrustQuestionWaitTest {
    @Test fun saysThatAQuestionStands() {
        val line = { why: String -> SendQueue.line(TypingState(queued = 2, blockedBy = why)) }
        assertEquals("Queued · waiting on a question in the pane (2 waiting)", line("trust"))
        assertEquals(line("modal"), line("trust"))
    }

    /** Nor does it wait for an answer where another view of Claude Code's has the keyboard. The computer's line, and the phone's. */
    @Test fun saysWhichViewIsOpen() {
        fun lines(view: String?) = SharedQueue.seed(SendKeysResult(ok = true, queued = 1, blockedBy = "modal", view = view))!!.let { "${SendQueue.line(it)} | ${SharedQueue.note(it)}" }
        for ((view, says) in listOf("transcript" to "the transcript view", "agents" to "the agents view", "helper" to "an agent's view"))
            assertEquals("Queued · $says is open in the pane (1 waiting) | Queued · $says is open on the screen (1 waiting)", lines(view))
        for (view in listOf(null, "a later one")) assertEquals("Queued · waiting on a question in the pane (1 waiting) | Queued · a dialog is open on the screen (1 waiting)", lines(view))
    }
}
