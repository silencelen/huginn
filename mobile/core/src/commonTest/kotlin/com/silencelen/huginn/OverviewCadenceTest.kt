package com.silencelen.huginn

import com.silencelen.huginn.ui.OverviewCadence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OverviewCadenceTest {
    @Test
    fun `the tab polls fast and the background slowly, never not at all`() {
        assertEquals(5_000, OverviewCadence.intervalMs(onTab = true))
        assertEquals(30_000, OverviewCadence.intervalMs(onTab = false))
        assertTrue(OverviewCadence.BACKGROUND_MS > OverviewCadence.FOREGROUND_MS)
    }

    @Test
    fun `the header comes with the session's first pass and every arrival at the tab`() {
        assertTrue(OverviewCadence.fetchHeader(onTab = false, haveHeader = false), "session start")
        assertFalse(OverviewCadence.fetchHeader(onTab = false, haveHeader = true), "behind the tab the cursor is enough")
        assertTrue(OverviewCadence.fetchHeader(onTab = true, haveHeader = true), "navigation refreshes")
    }

    @Test
    fun `behind the tab the first fetch waits a short settle after the open, well inside the background pace`() {
        // 12-05: the map still loads for every opened session, but after the
        // conversation has drawn and the open's own loads answered, plus this.
        assertTrue(OverviewCadence.SETTLE_MS in 1_000L..3_000L, "about two seconds: ${OverviewCadence.SETTLE_MS}")
        assertTrue(OverviewCadence.SETTLE_MS < OverviewCadence.BACKGROUND_MS, "the settle is not a background period")
    }

    @Test
    fun `a cached map is kept for its own session and dropped for another`() {
        assertTrue(OverviewCadence.keepCache("jotter", "jotter"))
        assertFalse(OverviewCadence.keepCache("jotter", "main"))
        assertFalse(OverviewCadence.keepCache(null, "main"))
    }
}
