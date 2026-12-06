package com.silencelen.huginn.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The desktop's first poll asks for the session list before or beside chats,
 * through the bounded helper; every later tick keeps its serial order and its
 * cadence. Reads the source (the loop hangs off the presence flow and the
 * core), as ProjectDashboardPollTest-style source checks do; timing and the
 * bound are :core's ColdRefreshTest. kotlin.test order: (expected, actual, message).
 */
class ColdTickWiringTest {

    private fun loop(): String {
        val text = File("src/main/kotlin/com/silencelen/huginn/desktop/AppStore.kt").readText()
        val body = text.substringAfter("private suspend fun pollLoop()").substringBefore("private suspend fun presenceTicker()")
        assertTrue(body.length in 500..12_000, "pollLoop read as ${body.length} chars: wrong slice")
        return body
    }

    @Test
    fun `tick zero runs through the bounded helper with the list first`() {
        val b = loop()
        val first = b.substringAfter("if (tick == 0)", "").substringBefore("} else {")
        assertTrue(first.contains("runBounded(COLD_REFRESH_LIMIT"), "tick 0 does not use the bounded run")
        val list = first.indexOf("refreshSessions()")
        val chats = first.indexOf("refreshChats()")
        assertTrue(list in 0 until chats, "the list is queued behind chats")
        val status = first.indexOf("refreshStatus()")
        assertTrue(status > chats, "status is not after chats")
    }

    @Test
    fun `later ticks keep their serial order and cadence`() {
        val b = loop()
        val later = b.substringAfter("} else {").substringBefore("syncDeviceRunner()")
        val order = listOf(
            "refreshChats()", "refreshSessions()", "refreshRounds()", "refreshDevices()", "refreshPads()",
            "refreshProjects()", "shouldProbeApps(", "_claudeSettingsAvailable.value == null",
            "tick % 4 == 0",
        )
        var at = -1
        for (s in order) {
            val i = later.indexOf(s)
            assertTrue(i > at, "later ticks: `$s` moved ($i after $at)")
            at = i
        }
        assertTrue(b.contains("tick != 0 && tick % HEADROOM_EVERY == 0"))
        assertTrue(b.contains("tick != 0 && _view.value == View.STATUS"))
        assertEquals(1, Regex("delay\\(POLL_MS\\)").findAll(b).count())
        assertFalse(b.substringBefore("if (tick == 0)").contains("refreshSessions()"), "the list is asked for before the tick split")
    }
}
