package com.silencelen.huginn.ui

import com.silencelen.huginn.data.SessionRuntime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class UpdateWaitingTest {
    @Test
    fun `only a stale session that is not already restarting gets the line`() {
        assertNotNull(UpdateWaiting.line(SessionRuntime(stale = true)))
        assertNotNull(UpdateWaiting.line(SessionRuntime(stale = true, auto = true)))
        assertNull(UpdateWaiting.line(SessionRuntime(stale = false)))
        assertNull(UpdateWaiting.line(SessionRuntime(stale = true, restarting = true)))
        assertNull(UpdateWaiting.line(null), "an older daemon sends no cell")
    }

    @Test
    fun `the words are quiet and the button says what it does`() {
        assertEquals("Restart now", UpdateWaiting.BUTTON)
        assert(!UpdateWaiting.LINE.contains("restart to update"))
    }

    @Test
    fun `an automatic update is promised only when the daemon says it will happen`() {
        assertEquals(UpdateWaiting.LINE, UpdateWaiting.line(SessionRuntime(stale = true, auto = true)))
        for (why in listOf("off", "attached", "gaveup")) {
            val line = UpdateWaiting.line(SessionRuntime(stale = true, auto = false, autoWhy = why))
            assertEquals(UpdateWaiting.LINE_MANUAL, line, why)
            assert(!line!!.contains("on its own"))
        }
        // A daemon older than the field says nothing either way: no promise.
        val unsure = UpdateWaiting.line(SessionRuntime(stale = true))
        assertEquals(UpdateWaiting.LINE_UNSURE, unsure)
        assert(!unsure!!.contains("on its own"))
        assert(UpdateWaiting.LINE_MANUAL.contains("Restart now") && UpdateWaiting.LINE_UNSURE.contains("Restart now"))
    }
}
