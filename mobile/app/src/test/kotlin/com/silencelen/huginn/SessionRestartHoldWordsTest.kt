package com.silencelen.huginn

import com.silencelen.huginn.data.RestartResult
import com.silencelen.huginn.ui.SessionRestart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The restart hold words, one by one.
 *
 * appd 3.30.4 added `background-unread`: the daemon holds the restart because
 * it could not count the session's background work (the scan did not come back
 * in time, or failed). That is not `background`, where work is known to be
 * running, so it gets words of its own; the wire word is never shown.
 *
 * NOTE this module is on org.junit: (message, expected, actual).
 */
class SessionRestartHoldWordsTest {

    @Test
    fun `an unread background count has its own plain words`() {
        val words = SessionRestart.holdWords("background-unread")
        assertEquals("not known whether work runs in the background", words)
        assertNotEquals("an unread count is not running work", SessionRestart.holdWords("background"), words)
    }

    @Test
    fun `the toast for a hold on an unread count says it plainly`() {
        val toast = SessionRestart.words("alex-1", RestartResult(queued = true, blockedBy = "background-unread"))
        assertEquals("Restarting alex-1 when it is free · waiting: not known whether work runs in the background", toast)
        assertFalse("the wire word reached the reader: $toast", toast.contains("background-unread"))
    }

    @Test
    fun `every other hold word reads as before, and an unknown word still shows raw`() {
        assertEquals("until Claude has finished", SessionRestart.holdWords("running"))
        assertEquals("a question on the Screen tab", SessionRestart.holdWords("dialog"))
        assertEquals("unsent text on the Screen tab", SessionRestart.holdWords("draft"))
        assertEquals("background work to finish", SessionRestart.holdWords("background"))
        assertEquals("it is open in a terminal", SessionRestart.holdWords("attached"))
        assertEquals("the server is busy", SessionRestart.holdWords("load"))
        assertEquals("quorum", SessionRestart.holdWords("quorum"))
        assertEquals("a word that only starts like a known one is still unknown", "background-later", SessionRestart.holdWords("background-later"))
    }
}
