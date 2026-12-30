package com.silencelen.huginn.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A setting is still found by the name it had before it got a plainer one. */
class OldNamesAreFoundTest {
    private val probe = SettingsProbe(headroom = true, enrolable = true, deviceOn = true, workScope = true, coreInstalled = true)

    private fun found(query: String) = SettingsSearch.hits(query, probe, Surface.DESKTOP, limit = 50).map { it.item.id }

    @Test
    fun `by the old name, whole and begun`() {
        for ((old, id) in listOf(
            "available to huginn" to "devices.this-machine",
            "available" to "devices.this-machine",
            "keep act mode while locked" to "devices.act-while-locked",
            "act mode" to "devices.act-while-locked",
            "hold new subagents" to "usage.stop-pct",
            "subagents" to "usage.stop-pct",
            "subagent" to "usage.stop-pct",
            "hold fable subagents" to "usage.stop-fable-pct",
            "heads-up at" to "usage.heads-up-pct",
            "heads-up message" to "usage.heads-up-text",
            "message" to "usage.heads-up-text",
            "start with your session" to "appearance.autostart",
        )) assertTrue(id in found(old), "\"$old\" does not find $id, only ${found(old)}")
    }

    @Test
    fun `what has no letters finds nothing rather than everything`() {
        for (q in listOf("", "  ", "?", "- -", "…")) assertEquals(emptyList(), found(q), "\"$q\"")
    }
}
