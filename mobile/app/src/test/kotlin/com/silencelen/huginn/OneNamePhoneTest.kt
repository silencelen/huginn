package com.silencelen.huginn

import com.silencelen.huginn.data.SessionRuntime
import com.silencelen.huginn.ui.SessionRestart
import com.silencelen.huginn.ui.SessionRowLook
import com.silencelen.huginn.ui.theme.stateWord
import org.junit.Assert.assertEquals
import org.junit.Test

/** A session's row says of its state what the widget and the desktop say of it. */
class OneNamePhoneTest {
    private fun row(state: String?, shells: Int = 0, runtime: SessionRuntime? = null) = SessionRowLook.says(SessionRowLook.of(state, shells, 0, runtime).word)

    @Test
    fun `a session needs you, works or is at rest`() {
        assertEquals(listOf("needs you", "working", "at rest"), listOf("attention", "running", "idle").map { row(it) })
        for (state in listOf("attention", "running", "idle")) assertEquals(stateWord(state), row(state))
    }

    @Test
    fun `what is no state of its own keeps its word`() {
        assertEquals("background work", row("idle", shells = 1))
        assertEquals(SessionRestart.RESTARTING, row("idle", runtime = SessionRuntime(restarting = true)))
    }
}
