package com.silencelen.huginn.share

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checker (C3, F2 + "stop on a dead capture"). ScreenProjection's grabber used to
 * answer null once its projection had ended, and ShareCapture took null as
 * "nothing new": it looked again every second for ever. The controller learned
 * of Android's end ONLY through the onStop ShareRuntime registered after
 * ScreenProjection.start(); an onStop in that window (or any other missed one)
 * left the share bound here and open, the notification with Stop gone, `busy`
 * true and every later Accept refused as "already sharing".
 *
 * Now the grabber of an ended projection answers ENDED, distinctly from "no
 * change": the capture ends, and the controller takes it as the system's Stop,
 * which is the person's Stop (asked again until it lands).
 */
class PhoneSharesDeadProjectionTest {
    private val r = Rig()

    @After fun done() = r.close()

    private fun live() {
        r.calls.listed = listOf(bound())
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        eventually(what = "the first look") { r.projection().looks.get() >= 1 }
    }

    @Test
    fun `a projection that ended without its onStop reaching the controller ends the capture and stops the share`() {
        live()
        // Android ended the projection; its onStop never reached PhoneShares.
        r.projection().ended = true
        eventually(2_000, "the capture of a dead projection ending") { "s1" !in r.shares.capturing.value }
        eventually(2_000, "the stop of the share bound here") { r.calls.count("stop:s1") == 1 }
        val seen = r.projection().lookedAfterEnd.get()
        stays(what = "a second stop, or a look") { r.calls.count("stop:s1") == 1 && r.projection().lookedAfterEnd.get() == seen }
        assertFalse("nothing stays busy", r.shares.busy.value)
    }

    @Test
    fun `a dead projection's stop is the person's - asked again until it lands`() {
        live()
        r.calls.stopFailures.set(2)
        r.projection().ended = true
        eventually(what = "three stop calls, the third lands") { r.calls.count("stop:s1") == 3 }
        stays(what = "a fourth stop") { r.calls.count("stop:s1") == 3 }
    }

    @Test
    fun `after a dead projection a new Accept works - nothing holds the phone as already sharing`() {
        live()
        r.projection().ended = true
        eventually(what = "the stop") { r.calls.count("stop:s1") == 1 }
        r.shares.onDigest(listOf(offered("s2")))
        r.shares.accept("s2")
        assertTrue("the next card's Accept opens Android's dialog", r.host.events.contains("consent:s2"))
        assertEquals(null, r.shares.notes.value["s2"])
    }

    /** A pause takes no look, so the grabber's ENDED is never seen: the gate itself sees the projection's end. */
    @Test
    fun `a projection that ends while the capture is paused ends the capture at once and stops the share`() {
        live()
        // The newest digest leaves the share out and the server cannot confirm it: a pause, no looks.
        r.calls.listed = listOf(offered())
        r.shares.onDigest(emptyList())
        Thread.sleep(100)
        val looks = r.projection().looks.get()
        stays(150, "a look while paused") { r.projection().looks.get() == looks }
        r.projection().ended = true
        eventually(2_000, "the paused capture of a dead projection ending") { "s1" !in r.shares.capturing.value }
        eventually(2_000, "the stop of the share bound here") { r.calls.count("stop:s1") == 1 }
    }

    @Test
    fun `Android's onStop and the dead grabber together stop the share once`() {
        live()
        r.projection().ended = true
        r.host.onStops.getValue("s1").invoke()
        eventually(what = "the stop") { r.calls.count("stop:s1") == 1 }
        stays(what = "a second stop") { r.calls.count("stop:s1") == 1 }
    }
}
