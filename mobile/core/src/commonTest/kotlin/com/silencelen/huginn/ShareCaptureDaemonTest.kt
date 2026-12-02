package com.silencelen.huginn

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.FrameSend
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.ShareCapture
import com.silencelen.huginn.data.ShareGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Checker (C2): the shared capture loop against the daemon's own frame rules. */
@OptIn(ExperimentalCoroutinesApi::class)
class ShareCaptureDaemonTest {

    private fun changing(): ScreenGrabber {
        var n = 0L
        return ScreenGrabber {
            val h = ++n
            object : ScreenLook {
                override val thumbHash = h
                override val at = 1L
                override fun encode(longEdge: Int, maxBytes: Int) = EncodedFrame(ByteArray(100), "image/jpeg", 16, 9)
            }
        }
    }

    /**
     * lib/shares.js frameProblem(): 429 when the next frame's headers arrive less
     * than 2.5 s after the LAST FRAME WAS RECEIVED (noteFrame sets lastRecvAt at
     * the end of the body). The loop spaces frames 3 s from the START of the
     * previous try, so any upload slower than 0.5 s makes every other frame a 429.
     */
    @Test
    fun `a one-second upload does not make every other frame a 429`() = runTest {
        var lastRecv = -1L
        val answers = mutableListOf<Int>()
        val capture = ShareCapture(
            kind = "watch",
            grabber = changing(),
            gate = { ShareGate.OPEN },
            send = { _, _, _ ->
                val tooSoon = lastRecv >= 0 && testScheduler.currentTime - lastRecv < 2_500
                if (tooSoon) {
                    answers += 429; FrameSend.Retry(slow = false)
                } else {
                    delay(1_000) // the body takes a second to go up
                    lastRecv = testScheduler.currentTime
                    answers += 201; FrameSend.Sent
                }
            },
            clock = { testScheduler.currentTime },
        )
        val job = launch { capture.run() }
        advanceTimeBy(60_000); runCurrent()
        job.cancel()
        assertEquals(0, answers.count { it == 429 }, "the daemon's answers: $answers")
    }

    /**
     * java.awt.Robot throws (AWTException, SecurityException, IllegalArgumentException
     * on a vanished device), and so will MediaProjection on Android (a revoked
     * projection). The loop is shared: a failed look must not escape it.
     */
    @Test
    fun `a look that throws does not escape the shared capture loop`() = runTest {
        var escaped: Throwable? = null
        val capture = ShareCapture(
            kind = "watch",
            grabber = ScreenGrabber { throw IllegalStateException("the screen could not be read") },
            gate = { ShareGate.OPEN },
            send = { _, _, _ -> FrameSend.Sent },
            clock = { testScheduler.currentTime },
        )
        val job = launch {
            try {
                capture.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                escaped = e
            }
        }
        advanceTimeBy(5_000); runCurrent()
        job.cancel()
        assertNull(escaped, "the exception left ShareCapture.run()")
    }
}
