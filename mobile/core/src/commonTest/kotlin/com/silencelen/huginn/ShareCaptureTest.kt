package com.silencelen.huginn

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.FrameSend
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import com.silencelen.huginn.data.ShareCapture
import com.silencelen.huginn.data.ShareGate
import com.silencelen.huginn.data.Shares
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The capture loop both clients run (docs/design/screen-share.md): look about
 * once a second, send only a CHANGED frame, never two closer than 3 s, one
 * frame for a screenshot, and nothing at all while the share is not open.
 *
 * The grabber is a counting fake: a look IS the capture, so its count is the
 * number of times the screen was read.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShareCaptureTest {

    private class Rig(val scope: TestScope) {
        var gate = ShareGate.OPEN
        var looks = 0
        /** The thumbnail hash the next look reports; change it to "change the screen". */
        var screen = 1L
        val sends = mutableListOf<Long>()
        val edges = mutableListOf<Int>()
        var answer: (Int) -> FrameSend = { FrameSend.Sent }
        var oversize = false

        val grabber = ScreenGrabber {
            looks++
            val hash = screen
            object : ScreenLook {
                override val thumbHash = hash
                override val at = 1_700_000_000_000 + scope.testScheduler.currentTime
                override fun encode(longEdge: Int, maxBytes: Int): EncodedFrame {
                    edges += longEdge
                    val n = if (oversize) maxBytes + 1 else 100
                    return EncodedFrame(ByteArray(n), "image/jpeg", longEdge, longEdge / 2)
                }
            }
        }

        fun capture(kind: String) = ShareCapture(
            kind = kind,
            grabber = grabber,
            gate = { gate },
            send = { _, _, _ -> sends += scope.testScheduler.currentTime; answer(sends.size) },
            clock = { scope.testScheduler.currentTime },
        )
    }

    @Test
    fun `nothing is looked at while the share is not confirmed open`() = runTest {
        val rig = Rig(this)
        rig.gate = ShareGate.UNKNOWN
        val job = launch { rig.capture("watch").run() }
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, rig.looks, "unknown is a pause, never a look")
        rig.gate = ShareGate.CLOSED
        advanceTimeBy(2_000); runCurrent()
        assertTrue(job.isCompleted, "closed ends the loop")
        assertEquals(0, rig.looks)
        assertEquals(0, rig.sends.size)
    }

    @Test
    fun `a watch sends only changed frames, never two closer than 3 s`() = runTest {
        val rig = Rig(this)
        val job = launch { rig.capture("watch").run() }
        // The screen changes on every look for 20 s.
        repeat(20) { advanceTimeBy(1_000); rig.screen++ }
        runCurrent()
        assertTrue(rig.sends.size >= 5, "it does send: ${rig.sends}")
        rig.sends.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= Shares.GAP_MS, "sends at $a and $b") }
        // Then the screen stops changing: its last state still goes up once the gap
        // allows, and after that looks go on and sends stop.
        advanceTimeBy(Shares.GAP_MS + 500); runCurrent()
        val sent = rig.sends.size
        val looked = rig.looks
        advanceTimeBy(20_000); runCurrent()
        assertEquals(sent, rig.sends.size, "an unchanged screen is never sent")
        assertTrue(rig.looks > looked, "but it is still looked at, about once a second")
        assertTrue(rig.looks - looked <= 21, "about once a second, not more: ${rig.looks - looked}")
        job.cancel()
    }

    @Test
    fun `the share closing stops the very next look`() = runTest {
        val rig = Rig(this)
        val job = launch { rig.capture("watch").run() }
        advanceTimeBy(5_500); runCurrent()
        val looked = rig.looks
        val sent = rig.sends.size
        rig.gate = ShareGate.CLOSED
        advanceTimeBy(30_000); runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(looked, rig.looks, "no look after the share closed")
        assertEquals(sent, rig.sends.size, "and no frame")
    }

    @Test
    fun `a screenshot is one frame, and then the capture just ends`() = runTest {
        val rig = Rig(this)
        val end = async { rig.capture("screenshot").run() }
        repeat(10) { advanceTimeBy(1_000); rig.screen++ }
        runCurrent()
        assertEquals(ShareCapture.End.SHOT_SENT, end.await())
        assertEquals(1, rig.sends.size, "one frame")
        assertEquals(1, rig.looks, "and no look after it")
    }

    @Test
    fun `a refused frame ends the capture - the share is not taking frames from here`() = runTest {
        val rig = Rig(this)
        rig.answer = { FrameSend.Refused }
        val end = async { rig.capture("watch").run() }
        repeat(10) { advanceTimeBy(1_000); rig.screen++ }
        assertEquals(ShareCapture.End.CLOSED, end.await())
        assertEquals(1, rig.sends.size)
        assertEquals(1, rig.looks)
    }

    @Test
    fun `a slow upload is sent again smaller, a busy one again later, within the gap`() = runTest {
        val rig = Rig(this)
        rig.answer = { n -> if (n == 1) FrameSend.Retry(slow = true) else if (n == 2) FrameSend.Retry(slow = false) else FrameSend.Sent }
        val job = launch { rig.capture("screenshot").run() }
        advanceTimeBy(15_000); runCurrent()
        assertEquals(3, rig.sends.size, "the frame is tried again until it lands: ${rig.sends}")
        assertEquals(Shares.LONG_EDGE, rig.edges.first())
        assertTrue(rig.edges[1] < rig.edges[0], "after a 408 the frame is re-encoded smaller: ${rig.edges}")
        rig.sends.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= Shares.GAP_MS) }
        assertTrue(job.isCompleted)
    }

    /** The long edges of the frames sent, in order; every upload changes the screen, so each next look sends. */
    private fun TestScope.edgesFor(answers: List<FrameSend>, sends: Int): List<Int> {
        val rig = Rig(this)
        rig.answer = { n -> rig.screen++; answers.getOrElse(n - 1) { FrameSend.Sent } }
        val job = launch { rig.capture("watch").run() }
        advanceTimeBy(4_000L * sends); runCurrent()
        job.cancel()
        return rig.edges.take(sends)
    }

    @Test
    fun `a shrunk frame grows back one step after 3 accepted uploads in a row, never sooner`() = runTest {
        val slow = FrameSend.Retry(slow = true)
        val full = Shares.LONG_EDGE
        val one = Shares.longEdgeFor(1)
        val two = Shares.longEdgeFor(2)
        assertEquals(
            listOf(full, one, two, two, two, one, one, one, full, full, full),
            edgesFor(listOf(slow, slow), sends = 11),
        )
    }

    @Test
    fun `an upload not accepted restarts the count of accepted ones`() = runTest {
        val slow = FrameSend.Retry(slow = true)
        val busy = FrameSend.Retry(slow = false)
        val sent = FrameSend.Sent
        val full = Shares.LONG_EDGE
        val one = Shares.longEdgeFor(1)
        assertEquals(
            listOf(full, one, one, one, one, one, one, one, one, one, full),
            edgesFor(listOf(slow, sent, sent, busy, sent, sent, FrameSend.Failed("the link"), sent, sent, sent), sends = 11),
        )
    }

    @Test
    fun `a frame that would pass 1_5 MiB is never sent`() = runTest {
        val rig = Rig(this)
        rig.oversize = true
        val job = launch { rig.capture("watch").run() }
        repeat(10) { advanceTimeBy(1_000); rig.screen++ }
        runCurrent()
        assertEquals(0, rig.sends.size)
        job.cancel()
    }

    /** Only the stop matters here; every other call is a mistake. */
    private class StopCalls(val hang: Boolean = false) : ShareCalls {
        val stops = mutableListOf<String>()
        override suspend fun shares(): List<Share> = error("not this")
        override suspend fun acceptShare(id: String, target: String, name: String?, kind: String?): Share = error("not this")
        override suspend fun declineShare(id: String): Share = error("not this")
        override suspend fun stopShare(id: String): Share {
            stops += id
            if (hang) awaitCancellation()
            return Share(id = id, state = "ended")
        }
        override suspend fun startShare(session: String, target: String, name: String?, kind: String?): Share = error("not this")
        override suspend fun sendShareFrame(id: String, frame: EncodedFrame, seq: Long, at: Long): FrameSend = error("not this")
    }

    @Test
    fun `a look that throws ends the capture with one stop call, and it is logged`() = runTest {
        val calls = StopCalls()
        val logged = mutableListOf<String>()
        var looks = 0
        val capture = ShareCapture(
            kind = "watch",
            grabber = ScreenGrabber { looks++; throw IllegalArgumentException("the screen device is gone") },
            gate = { ShareGate.OPEN },
            send = { _, _, _ -> FrameSend.Sent },
            clock = { testScheduler.currentTime },
            calls = calls,
            shareId = "s-1",
            log = { logged += it },
        )
        val end = async { capture.run() }
        advanceTimeBy(30_000); runCurrent()
        assertEquals(ShareCapture.End.FAILED, end.await())
        assertEquals(1, looks, "the capture ends at the first throw: no look after it")
        assertEquals(listOf("s-1"), calls.stops, "one stop: the person did not press Stop, but the capture cannot go on")
        assertTrue(logged.any { "the screen device is gone" in it }, "logged: $logged")
    }

    @Test
    fun `an upload that throws ends the capture with one stop call`() = runTest {
        val calls = StopCalls()
        val rig = Rig(this)
        val capture = ShareCapture(
            kind = "watch",
            grabber = rig.grabber,
            gate = { ShareGate.OPEN },
            send = { _, _, _ -> throw IllegalStateException("the body could not be written") },
            clock = { testScheduler.currentTime },
            calls = calls,
            shareId = "s-2",
            log = {},
        )
        val end = async { capture.run() }
        repeat(10) { advanceTimeBy(1_000); rig.screen++ }
        assertEquals(ShareCapture.End.FAILED, end.await())
        assertEquals(1, rig.looks)
        assertEquals(listOf("s-2"), calls.stops)
    }

    @Test
    fun `the stop after a throw is bounded when the daemon does not answer`() = runTest {
        val calls = StopCalls(hang = true)
        val capture = ShareCapture(
            kind = "watch",
            grabber = ScreenGrabber { throw IllegalStateException("no screen") },
            gate = { ShareGate.OPEN },
            send = { _, _, _ -> FrameSend.Sent },
            clock = { testScheduler.currentTime },
            calls = calls,
            shareId = "s-3",
            log = {},
        )
        val end = async { capture.run() }
        advanceTimeBy(Shares.STOP_MS + 1_000); runCurrent()
        assertTrue(end.isCompleted, "the loop does not wait on a stop that never answers")
        assertEquals(ShareCapture.End.FAILED, end.await())
        assertEquals(listOf("s-3"), calls.stops)
    }

    @Test
    fun `a capture cancelled from outside is not a failure and makes no stop call`() = runTest {
        val calls = StopCalls()
        val rig = Rig(this)
        val capture = ShareCapture(
            kind = "watch",
            grabber = rig.grabber,
            gate = { ShareGate.OPEN },
            send = { _, _, _ -> FrameSend.Sent },
            clock = { testScheduler.currentTime },
            calls = calls,
            shareId = "s-4",
            log = {},
        )
        val job = launch { capture.run() }
        advanceTimeBy(5_500); runCurrent()
        job.cancel()
        advanceTimeBy(10_000); runCurrent()
        assertTrue(job.isCancelled)
        assertEquals(emptyList(), calls.stops, "Stop, the share closing or quit cancels the capture; whoever cancels it stops the share")
    }
}
