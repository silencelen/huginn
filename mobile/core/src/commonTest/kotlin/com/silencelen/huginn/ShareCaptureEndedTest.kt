package com.silencelen.huginn

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.FrameSend
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import com.silencelen.huginn.data.ShareCapture
import com.silencelen.huginn.data.ShareGate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A grabber whose screen source has ended for good (Android's projection
 * stopped) says so with [ScreenGrabber.ENDED], distinctly from "no change"
 * (null): the capture ends at once with [ShareCapture.End.ENDED] instead of
 * looking again every second for ever. It makes no stop call of its own: the
 * client that runs the capture decides what that end means (on the phone it is
 * the system's Stop, which is the person's).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShareCaptureEndedTest {

    private class Stops : ShareCalls {
        val stops = mutableListOf<String>()
        override suspend fun stopShare(id: String): Share { stops += id; return Share(id = id, state = "ended") }
        override suspend fun shares(): List<Share> = emptyList()
        override suspend fun acceptShare(id: String, target: String, name: String?, kind: String?): Share = error("unused")
        override suspend fun declineShare(id: String): Share = error("unused")
        override suspend fun startShare(session: String, target: String, name: String?, kind: String?): Share = error("unused")
        override suspend fun sendShareFrame(id: String, frame: EncodedFrame, seq: Long, at: Long): FrameSend = error("unused")
    }

    private fun look(n: Int) = object : ScreenLook {
        override val thumbHash = n.toLong()
        override val at = 1_700_000_000_000L + n
        override fun encode(longEdge: Int, maxBytes: Int) = EncodedFrame(ByteArray(100), "image/jpeg", 160, 90)
    }

    @Test
    fun `an ended source ends the capture at once - no look after it, no frame, no stop call of its own`() = runTest {
        val calls = Stops()
        var looks = 0
        var ended = false
        val sends = mutableListOf<Long>()
        val capture = ShareCapture(
            kind = "watch",
            grabber = ScreenGrabber { looks++; if (ended) ScreenGrabber.ENDED else look(looks) },
            gate = { ShareGate.OPEN },
            send = { _, seq, _ -> sends += seq; FrameSend.Sent },
            clock = { testScheduler.currentTime },
            lookMs = 1_000,
            gapMs = 3_000,
            calls = calls,
            shareId = "s-1",
            log = {},
        )
        val end = async { capture.run() }
        advanceTimeBy(500); runCurrent()
        assertEquals(1, sends.size, "the first look went up")
        ended = true
        advanceTimeBy(1_000); runCurrent()
        assertTrue(end.isCompleted, "the capture of an ended source is over at its next look")
        assertEquals(ShareCapture.End.ENDED, end.await())
        val seen = looks
        advanceTimeBy(30_000); runCurrent()
        assertEquals(seen, looks, "no look after the source ended")
        assertEquals(1, sends.size, "no frame after the source ended")
        assertEquals(emptyList(), calls.stops, "the capture makes no stop call: its client decides what the end means")
    }

    @Test
    fun `no change is not an end - the capture looks again`() = runTest {
        var looks = 0
        val capture = ShareCapture(
            kind = "watch",
            grabber = ScreenGrabber { looks++; null },
            gate = { ShareGate.OPEN },
            send = { _, _, _ -> FrameSend.Sent },
            clock = { testScheduler.currentTime },
            lookMs = 1_000,
            log = {},
        )
        val end = async { capture.run() }
        advanceTimeBy(10_500); runCurrent()
        assertTrue(looks >= 10, "a null look is no change: looked $looks times")
        assertTrue(!end.isCompleted, "no change never ends the capture")
        end.cancel()
    }
}
