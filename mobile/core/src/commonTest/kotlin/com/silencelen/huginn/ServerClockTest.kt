package com.silencelen.huginn

import com.silencelen.huginn.data.ServerClock
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerClockTest {
    private var wall = 1_800_000_000_000L
    private var steady = 50_000L
    /** The server's own, five minutes ahead of this device. */
    private var server = wall + 300_000
    private fun clock(sleeps: Boolean = true) = ServerClock({ wall }, { steady }, sleeps)
    private fun goes(ms: Long) { wall += ms; steady += ms; server += ms }
    private fun ServerClock.hears(late: Long = 0) { val said = server / 1000 * 1000; goes(late); heard(said) }
    private fun ServerClock.isRight(within: Long = 1_600) = assertTrue(abs(nowMs() - server) <= within, "off by ${nowMs() - server}")

    @Test fun aDeviceThatIsFiveMinutesBehind() {
        val c = clock()
        assertEquals(wall, c.nowMs())
        c.hears()
        c.isRight()
        goes(120_000)
        c.isRight()
        // What the server says of 14:32 is five minutes earlier on this device's own clock: for the system, which counts by that one.
        assertTrue(abs(c.onThisDevice(server + 60_000) - (wall + 60_000)) <= 1_600)
    }

    @Test fun anAnswerThatWasReadLateChangesNothing() {
        val c = clock()
        c.hears()
        repeat(3) { goes(8_000); c.hears(); goes(8_000); c.hears(late = 9_000); c.isRight() }
    }

    @Test fun oneReadLateAtFirstIsPutRightByTheNext() {
        val c = clock()
        c.hears(late = 30_000)
        c.hears()
        c.isRight()
    }

    @Test fun theDevicesClockIsPutBackOrForward() {
        val c = clock(sleeps = false)
        c.hears()
        for (jump in listOf(-300_000L, 3_600_000L)) { wall += jump; c.isRight(); goes(5_000); c.hears(); c.isRight() }
        val d = clock(sleeps = true)
        d.hears()
        wall -= 300_000
        d.isRight()
        // Forward is what a sleep looks like as well: two answers say which of them it was.
        wall += 3_600_000
        repeat(2) { goes(2_000); d.hears() }
        d.isRight()
    }

    @Test fun aComputerThatSleptAnHour() {
        val c = clock(sleeps = true)
        c.hears()
        wall += 3_600_000; server += 3_600_000
        c.isRight()
    }

    @Test fun beforeTheFirstAnswerWhatWasKnownLastTime() {
        val c = clock()
        c.startsWith(300_000)
        c.isRight()
        assertEquals(300_000, c.aheadMs())
    }
}
