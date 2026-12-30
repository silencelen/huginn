package com.silencelen.huginn

import com.silencelen.huginn.data.SessionRuntime
import com.silencelen.huginn.ui.SessionRowLook
import com.silencelen.huginn.ui.SessionRowLook.Dot
import com.silencelen.huginn.ui.SessionRowLook.Tone
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The session list's green dot means working. Background shells (watch loops,
 * monitors) are shown in words, muted, and never turn the dot or the word green.
 */
class SessionRowLookTest {
    private val cycling = SessionRuntime(restarting = true)

    @Test fun `idle with background shells is a quiet dot and a muted word`() {
        val l = SessionRowLook.of("idle", bgShells = 3, bgAgents = 0, runtime = null)
        assertEquals(Dot.STATE, l.dot)
        assertEquals("background work", l.word)
        assertEquals(Tone.MUTED, l.tone)
        assertEquals(Tone.MUTED, l.bgLineTone)
        assertEquals(true, l.showBackgroundLine)
    }

    @Test fun `idle with agents only is the same`() {
        val l = SessionRowLook.of("idle", bgShells = 0, bgAgents = 2, runtime = null)
        assertEquals(Dot.STATE, l.dot)
        assertEquals("background work", l.word)
        assertEquals(Tone.MUTED, l.tone)
    }

    @Test fun `running pulses in the working colour with or without background work`() {
        for ((s, a) in listOf(0 to 0, 2 to 1)) {
            val l = SessionRowLook.of("running", s, a, null)
            assertEquals(Dot.PULSE_WORKING, l.dot)
            assertEquals(Tone.WORKING, l.tone)
            assertEquals("working", l.word)
            assertEquals(Tone.MUTED, l.bgLineTone)
        }
    }

    @Test fun `attention keeps its colour and never turns working green`() {
        val l = SessionRowLook.of("attention", 2, 1, null)
        assertEquals(Dot.STATE, l.dot)
        assertEquals(Tone.ATTENTION, l.tone)
        assertEquals("needs you", l.word)
    }

    @Test fun `restarting with background work keeps the restarting look`() {
        val l = SessionRowLook.of("idle", 2, 0, cycling)
        assertEquals(Dot.PULSE_WORKING, l.dot)
        assertEquals("restarting", l.word)
        assertEquals(Tone.WORKING, l.tone)
    }

    @Test fun `an unknown state with background work has the shell dot and no green`() {
        for (st in listOf<String?>(null, "weird")) {
            val l = SessionRowLook.of(st, 4, 0, null)
            assertEquals(Dot.STATE, l.dot)
            assertEquals(Tone.MUTED, l.tone)
        }
    }

    @Test fun `idle with nothing in the background says waiting`() {
        val l = SessionRowLook.of("idle", 0, 0, null)
        assertEquals(Dot.STATE, l.dot)
        assertEquals("waiting", l.word)
        assertEquals(Tone.MUTED, l.tone)
        assertEquals(false, l.showBackgroundLine)
    }

    /** One task whose name the server does not know was an empty line in the row. */
    @Test fun `what runs behind a session is said, and never with an empty line`() {
        assertEquals("1 background task", SessionRowLook.backgroundLine(null, 1, 0))
        assertEquals("1 background task", SessionRowLook.backgroundLine(" ", 1, 0))
        assertEquals("3 background tasks  ·  1 helper", SessionRowLook.backgroundLine(null, 3, 1))
        assertEquals("◦ sleep 10", SessionRowLook.backgroundLine("sleep 10", 1, 0))
        assertEquals("◦ sleep 10  ·  +2 more  ·  2 helpers", SessionRowLook.backgroundLine("sleep 10", 3, 2))
        assertEquals("2 helpers", SessionRowLook.backgroundLine(null, 0, 2))
        assertEquals(null, SessionRowLook.backgroundLine(null, 0, 0))
        for (task in listOf(null, "", "x")) for (shells in 0..2) for (agents in 0..2) {
            assertEquals(true, SessionRowLook.backgroundLine(task, shells, agents)?.isNotBlank() ?: true)
        }
    }
}
