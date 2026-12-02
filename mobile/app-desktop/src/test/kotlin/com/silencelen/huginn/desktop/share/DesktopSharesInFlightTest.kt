package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.FrameSend
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import com.silencelen.huginn.data.ShareClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Checker (C2): the window between this computer's Accept reaching the daemon
 * and its answer coming back. The card still shows Accept AND Decline, and the
 * watch digest can put the banner (with Stop) up before the answer lands. A
 * press of Decline or Stop in that window, or the share ending elsewhere, must
 * mean nothing is read off the screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopSharesInFlightTest {

    private val me = "desk-1"
    private val id = "0b6f4c1e-0000-4000-8000-00000000abcd"

    // The screen the person picked on the card (this rig reads no real screen).
    private val pin = ScreenPin("\\Display0", LEFT)

    private fun share(state: String, client: String? = null) = Share(
        id = id, session = "main", requestedAt = 5, kind = "watch", reason = "to see the build", state = state,
        client = client?.let { ShareClient(it, "desktop", "pc") }, target = client?.let { "screen" },
    )

    /** A daemon that behaves like C1's lib/shares.js: Accept binds at once, its answer is held. */
    private inner class Server {
        var state = "offered"
        val answer = CompletableDeferred<Unit>()
        val stops = mutableListOf<String>()
        val frames = mutableListOf<Long>()
        val calls = object : ShareCalls {
            override suspend fun shares() = listOf(share(state, me))
            override suspend fun acceptShare(id: String, target: String, name: String?, kind: String?): Share {
                state = "accepted"
                val s = share("accepted", me)
                answer.await()
                return s
            }
            override suspend fun declineShare(id: String): Share {
                // lib/shares.js decline(): an accepted share is 409 "stop it instead".
                if (state != "offered") throw HuginnClient.HuginnException(409, "this share was accepted: stop it instead")
                state = "declined"
                return share("declined")
            }
            override suspend fun stopShare(id: String): Share {
                stops += id; state = "ended"; return share("ended", me)
            }
            override suspend fun startShare(session: String, target: String, name: String?, kind: String?): Share = error("unused")
            override suspend fun sendShareFrame(id: String, frame: EncodedFrame, seq: Long, at: Long): FrameSend {
                frames += seq
                return if (state == "accepted" || state == "live") FrameSend.Sent else FrameSend.Refused
            }
        }
    }

    private fun rig(scope: TestScope, server: Server, looks: IntArray) = DesktopShares(
        scope = scope.backgroundScope,
        calls = server.calls,
        clientId = { me },
        clientName = { "pc" },
        grabber = {
            ScreenGrabber {
                looks[0]++
                val h = looks[0].toLong()
                object : ScreenLook {
                    override val thumbHash = h
                    override val at = 1L
                    override fun encode(longEdge: Int, maxBytes: Int) = EncodedFrame(ByteArray(10), "image/jpeg", 16, 9)
                }
            }
        },
        refusal = { null },
        watchLive = { true },
        clock = { scope.testScheduler.currentTime },
        defaultScreen = { 0 },
    )

    @Test
    fun `Decline pressed while this computer's Accept is on its way captures nothing`() = runTest {
        val server = Server()
        val looks = IntArray(1)
        val shares = rig(this, server, looks)
        shares.onDigest(listOf(share("offered")))
        shares.accept(id, pin)
        runCurrent() // the Accept reached the daemon; its answer has not come back, the card still shows
        assertEquals(listOf(id), shares.offers.value.map { it.id }, "the card (with Decline) is still up")
        shares.decline(id) // the person's no
        runCurrent()
        server.answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, looks[0], "the person pressed Decline: nothing may be read off the screen")
        assertEquals(emptyList(), server.frames, "the person pressed Decline: no frame may go up")
    }

    @Test
    fun `Stop on the banner while this computer's Accept is on its way captures nothing`() = runTest {
        val server = Server()
        val looks = IntArray(1)
        val shares = rig(this, server, looks)
        shares.onDigest(listOf(share("offered")))
        shares.accept(id, pin)
        runCurrent()
        // The watch digest outruns the Accept's own answer: the banner with Stop is up.
        shares.onDigest(listOf(share("accepted", me)))
        assertEquals(listOf(id), shares.banners.value.map { it.id })
        shares.stop(id)
        runCurrent()
        assertEquals(listOf(id), server.stops)
        shares.onDigest(emptyList()) // the daemon's next digest: the share is no longer open
        server.answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, looks[0], "a look after the person's Stop")
        assertEquals(emptyList(), server.frames, "a frame uploaded after the person's Stop")
    }

    @Test
    fun `a share that ends while this computer's Accept is on its way is never looked at`() = runTest {
        val server = Server()
        val looks = IntArray(1)
        val shares = rig(this, server, looks)
        shares.onDigest(listOf(share("offered")))
        shares.accept(id, pin)
        runCurrent()
        server.state = "ended" // the session's watch_stop, or Stop on the phone
        shares.onDigest(emptyList()) // and the digest says so before the Accept's answer lands
        server.answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, looks[0], "the digest already said the share is not open")
        assertEquals(emptyList(), server.frames)
    }

    /** E8: every FilterChip takes the brand's colours (ui/theme/Chips.kt), never Material's violet. */
    @Test
    fun `the screen chips use the brand's chip colours`() {
        val src = File("src/main/kotlin/com/silencelen/huginn/desktop/share/ShareStrip.kt").readText()
        val calls = Regex("FilterChip\\(").findAll(src).map { m -> src.substring(m.range.first, minOf(src.length, m.range.first + 400)) }.toList()
        assertTrue(calls.isNotEmpty())
        for (c in calls) assertTrue("huginnFilterChipColors()" in c, "a FilterChip without colors = huginnFilterChipColors(): $c")
    }
}
