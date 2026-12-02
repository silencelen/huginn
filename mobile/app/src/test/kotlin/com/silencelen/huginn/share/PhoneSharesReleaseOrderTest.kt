package com.silencelen.huginn.share

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R3: the stop is asked through the latch FIRST, then the projection is released.
 * Releasing it takes the capture service out of the foreground, and Android may
 * end a background process soon after: the stop must already be on its way.
 * The capture itself ends before both, so no look follows the press.
 */
class PhoneSharesReleaseOrderTest {
    private val r = Rig()

    @After fun done() = r.close()

    private fun live() {
        r.calls.listed = listOf(bound())
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        eventually(what = "frames") { r.calls.count("frame:s1") >= 1 }
        r.projection().onEnd = { r.calls.log += "end:s1" }
    }

    private fun order() = r.calls.log.filter { it == "stop:s1" || it == "end:s1" }

    @Test
    fun `the person's Stop asks the stop before it releases the projection`() {
        live()
        r.shares.stop("s1")
        assertTrue("the projection ends with the press", r.projection().ended)
        assertEquals(listOf("stop:s1", "end:s1"), order())
    }

    @Test
    fun `Android's own Stop asks the stop before the projection is released here`() {
        live()
        r.host.onStops.getValue("s1").invoke()
        eventually(what = "the stop") { r.calls.count("stop:s1") == 1 }
        assertEquals(listOf("stop:s1", "end:s1"), order())
    }

    @Test
    fun `a dead projection's stop is asked before the app lets its projection go`() {
        live()
        r.projection().ended = true
        eventually(what = "the stop and the release") { r.calls.count("end:s1") == 1 }
        assertEquals(listOf("stop:s1", "end:s1"), order())
        assertTrue(r.shares.capturing.value.isEmpty())
    }
}
