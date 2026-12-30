package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.ServerClock
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** On a computer whose clock is set forward or back a question's time goes on as it did. */
class SteadyClockTest {
    private var wall = 1_800_000_000_000L
    private var since = 90_000.25

    private fun clock(os: String, uptime: () -> String = { "%.2f 4711.03\n".format(java.util.Locale.ROOT, since) }) =
        ServerClock({ wall }, { 0L }).also { SteadyClock.start(os, it, uptime); it.heard(wall) }

    @Test fun `an hour forward and an hour back change nothing`() {
        val c = clock("Linux")
        val was = c.nowMs()
        for (jump in listOf(3_600_000L, -7_200_000L)) {
            wall += jump; since += 5
            assertTrue(abs(c.nowMs() - was) <= 11_000, "off by ${c.nowMs() - was}")
        }
        assertTrue(abs(c.nowMs() - was - 10_000) <= 20, "${c.nowMs() - was}")
    }

    /** A laptop that slept: the seconds since its start went on. */
    @Test fun `a sleep counts`() {
        val c = clock("Linux")
        val was = c.nowMs()
        since += 1_800; wall += 1_800_000
        assertTrue(abs(c.nowMs() - was - 1_800_000) <= 20)
    }

    @Test fun `what is no such file`() {
        for (s in listOf("", " ", "NaN 1", "-3 1", "Infinity", "up 3 days")) assertNull(SteadyClock.sinceStart { s }, s)
        assertNull(SteadyClock.sinceStart { error("no such file") })
        assertEquals(12_340L, SteadyClock.sinceStart { "12.34 99.1" })
        // Without it the clock is what it was: a sleep looks like a clock set forward, and is believed.
        val c = clock("Linux") { error("no such file") }
        val was = c.nowMs()
        wall += 60_000
        assertEquals(was + 60_000, c.nowMs())
    }

    @Test fun `once it was there and then it is not the time stands and does not jump`() {
        var there = true
        val c = clock("Linux") { if (there) "$since 1" else error("gone") }
        since += 7
        val was = c.nowMs()
        there = false; wall += 3_600_000
        assertEquals(was, c.nowMs())
    }

    @Test fun `on a Mac it stays as it was`() {
        val c = clock("Mac OS X") { error("asked for a file that no Mac has") }
        val was = c.nowMs()
        wall += 60_000
        assertEquals(was + 60_000, c.nowMs())
    }
}
