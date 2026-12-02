package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.FrameSend
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import com.silencelen.huginn.data.ShareClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.Shares
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.common.labelsOf
import com.silencelen.huginn.desktop.ui.common.sessionMenu
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The desktop's half of the consent rule (C2 attack list E1, E2, E5, E7).
 *
 * The grabber counts: a look is a Robot capture in production, so "no look"
 * is "nothing was read off the screen". Every test drives the controller the
 * way the app does - digests from the watch stream, the person's clicks - and
 * checks the count.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopSharesTest {

    private val me = "desk-1"
    private val id = "0b6f4c1e-0000-4000-8000-00000000abcd"

    private fun share(state: String, client: String? = null, kind: String = "watch", sid: String = id) = Share(
        id = sid, session = "main", requestedAt = 5, kind = kind, reason = "to see the build", state = state,
        client = client?.let { ShareClient(it, "desktop", "pc") }, target = client?.let { "screen" },
    )

    private class Calls(val me: String) : ShareCalls {
        val accepted = mutableListOf<String>()
        val declined = mutableListOf<String>()
        val stopped = mutableListOf<String>()
        val started = mutableListOf<String>()
        val frames = mutableListOf<Long>()
        var list: () -> List<Share> = { emptyList() }
        var acceptAnswer: (String) -> Share = { error("unset") }
        var frameAnswer: () -> FrameSend = { FrameSend.Sent }
        var kind = "watch"
        override suspend fun shares() = list()
        override suspend fun acceptShare(id: String, target: String, name: String?, kind: String?): Share {
            accepted += id; return acceptAnswer(id)
        }
        override suspend fun declineShare(id: String): Share { declined += id; return Share(id = id, state = "declined") }
        override suspend fun stopShare(id: String): Share { stopped += id; return Share(id = id, state = "ended") }
        override suspend fun startShare(session: String, target: String, name: String?, kind: String?): Share {
            started += session
            return Share(id = "own-1", session = session, kind = "watch", reason = Shares.OWN_REASON, state = "accepted", client = ShareClient(me), target = target)
        }
        override suspend fun sendShareFrame(id: String, frame: EncodedFrame, seq: Long, at: Long): FrameSend {
            frames += seq; return frameAnswer()
        }
    }

    private class Rig(scope: TestScope, val calls: Calls, refusal: String? = null, live: Boolean = true) {
        var looks = 0
        var screen = 0L
        var watchLive = live
        val shares = DesktopShares(
            scope = scope.backgroundScope,
            calls = calls,
            clientId = { calls.me },
            clientName = { "pc" },
            // One screen to pin: with none, a press is refused (no screen to share).
            screens = FakeDesk(listOf(FakeScreen("\\Display0", LEFT))),
            grabber = {
                ScreenGrabber {
                    looks++
                    val h = ++screen   // every look a changed screen: the worst case for "no frame after"
                    object : ScreenLook {
                        override val thumbHash = h
                        override val at = 1L
                        override fun encode(longEdge: Int, maxBytes: Int) = EncodedFrame(ByteArray(10), "image/jpeg", 16, 9)
                    }
                }
            },
            refusal = { refusal },
            watchLive = { watchLive },
            clock = { scope.testScheduler.currentTime },
        )
    }

    @Test
    fun `an offer captures nothing, and neither does Decline`() = runTest {
        val rig = Rig(this, Calls(me))
        rig.shares.onDigest(listOf(share("offered")))
        assertEquals(listOf(id), rig.shares.offers.value.map { it.id })
        advanceTimeBy(30_000); runCurrent()
        rig.shares.decline(id)
        advanceTimeBy(30_000); runCurrent()
        assertEquals(listOf(id), rig.calls.declined)
        assertEquals(0, rig.looks)
        assertEquals(emptyList(), rig.shares.offers.value, "the card closes on Decline")
    }

    @Test
    fun `the digest saying accepted-by-this-id is not the person's consent here`() = runTest {
        val rig = Rig(this, Calls(me))
        rig.shares.onDigest(listOf(share("accepted", client = me)))
        rig.shares.onDigest(listOf(share("live", client = me)))
        advanceTimeBy(30_000); runCurrent()
        assertEquals(0, rig.looks, "any token holder can claim this id: only our own Accept captures")
        assertEquals(listOf(id), rig.shares.banners.value.map { it.id }, "but the banner with Stop shows")
    }

    @Test
    fun `Accept captures, and Stop here ends it before the stop call, with no frame after`() = runTest {
        val rig = Rig(this, Calls(me).apply { acceptAnswer = { share("accepted", client = me) } })
        // The server confirms the share before the first look (CONTRACT, 12-01).
        rig.calls.list = { listOf(share("live", client = me)) }
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(id)
        advanceTimeBy(10_500); runCurrent()
        assertTrue(rig.looks > 0 && rig.calls.frames.isNotEmpty(), "looks ${rig.looks} frames ${rig.calls.frames}")
        assertTrue(id in rig.shares.capturing.value)
        val looked = rig.looks
        val sent = rig.calls.frames.size
        rig.shares.stop(id)
        advanceTimeBy(30_000); runCurrent()
        assertEquals(listOf(id), rig.calls.stopped)
        assertEquals(looked, rig.looks, "no look after Stop")
        assertEquals(sent, rig.calls.frames.size, "no frame after Stop")
        assertFalse(id in rig.shares.capturing.value)
    }

    @Test
    fun `the share ending anywhere else stops the capture within one look`() = runTest {
        // Each way a share stops being open while this desktop captures it.
        val ends: List<Pair<String, (Rig) -> Unit>> = listOf(
            "Stop on another client" to { r -> r.calls.list = { listOf(share("ended", me).copy(endedBy = "user")) }; r.shares.onDigest(emptyList()) },
            "another client won" to { r -> r.shares.onDigest(listOf(share("live", client = "phone-9"))) },
            "a daemon restart" to { r -> r.calls.list = { listOf(share("ended", me).copy(endedBy = "daemon")) }; r.shares.onDigest(emptyList()) },
            "the share is gone from the list" to { r -> r.calls.list = { emptyList() }; r.shares.onDigest(emptyList()) },
            "an older daemon now" to { r -> r.calls.list = { throw HuginnClient.HuginnException(404, "not found") }; r.shares.onDigest(null) },
            "the server refuses the next frame" to { r -> r.calls.frameAnswer = { FrameSend.Refused } },
        )
        for ((why, end) in ends) {
            val rig = Rig(this, Calls(me).apply { acceptAnswer = { share("accepted", client = me) } })
            rig.calls.list = { listOf(share("live", client = me)) }
            rig.shares.onDigest(listOf(share("offered")))
            rig.shares.accept(id)
            advanceTimeBy(4_500); runCurrent()
            assertTrue(rig.looks > 0, why)
            end(rig)
            advanceTimeBy(3_500); runCurrent()   // the next upload is due at most 3 s on
            val looked = rig.looks
            val sent = rig.calls.frames.size
            advanceTimeBy(30_000); runCurrent()
            assertEquals(looked, rig.looks, "$why: no look after the share closed")
            assertEquals(sent, rig.calls.frames.size, "$why: no frame after")
            assertFalse(id in rig.shares.capturing.value, why)
            assertEquals(emptyList(), rig.calls.stopped, "$why: nobody pressed Stop here, so no stop call")
        }
    }

    @Test
    fun `with the watch stream down, every look is confirmed with the server first`() = runTest {
        val rig = Rig(this, Calls(me).apply { acceptAnswer = { share("accepted", client = me) } }, live = false)
        rig.calls.list = { listOf(share("live", client = me)) }
        rig.shares.accept(id)
        advanceTimeBy(5_500); runCurrent()
        val looked = rig.looks
        assertTrue(looked > 0)
        rig.calls.list = { throw RuntimeException("core unreachable") }
        advanceTimeBy(10_000); runCurrent()
        assertEquals(looked, rig.looks, "not knowing is a pause: nothing is read while the share cannot be confirmed")
        rig.calls.list = { listOf(share("ended", client = me)) }
        advanceTimeBy(5_000); runCurrent()
        assertFalse(id in rig.shares.capturing.value)
        assertEquals(looked, rig.looks)
    }

    @Test
    fun `a screenshot is one frame, and the client never calls stop for it`() = runTest {
        val rig = Rig(this, Calls(me).apply { acceptAnswer = { share("accepted", client = me, kind = "screenshot") } })
        rig.calls.list = { listOf(share("live", client = me, kind = "screenshot")) }
        rig.shares.onDigest(listOf(share("offered", kind = "screenshot")))
        rig.shares.accept(id)
        advanceTimeBy(30_000); runCurrent()
        assertEquals(1, rig.calls.frames.size)
        assertEquals(1, rig.looks)
        assertEquals(emptyList(), rig.calls.stopped, "a stop would withhold the frame from the session")
    }

    @Test
    fun `on Wayland Accept is refused with the reason and nothing is captured`() = runTest {
        val rig = Rig(this, Calls(me).apply { acceptAnswer = { share("accepted", client = me) } }, refusal = Shares.WAYLAND_REFUSAL)
        rig.shares.onDigest(listOf(share("offered")))
        assertEquals(Shares.WAYLAND_REFUSAL, rig.shares.refusal)
        rig.shares.accept(id)
        rig.shares.startOwn("main")
        advanceTimeBy(30_000); runCurrent()
        assertEquals(emptyList(), rig.calls.accepted, "the share stays offered for a client that can take it")
        assertEquals(emptyList(), rig.calls.started)
        assertEquals(0, rig.looks)
        assertEquals(Shares.WAYLAND_REFUSAL, rig.shares.notes.value[id])
    }

    @Test
    fun `Share screen starts this client's own share and captures it`() = runTest {
        val rig = Rig(this, Calls(me))
        rig.calls.list = { listOf(share("live", client = me, sid = "own-1")) }
        rig.shares.onDigest(emptyList())
        assertTrue(rig.shares.supported.value)
        rig.shares.startOwn("main")
        advanceTimeBy(5_000); runCurrent()
        assertEquals(listOf("main"), rig.calls.started)
        assertTrue(rig.looks > 0)
        assertTrue("own-1" in rig.shares.capturing.value)
    }

    @Test
    fun `an older daemon has no shares - no card, no menu item, no error`() = runTest {
        val rig = Rig(this, Calls(me))
        rig.shares.onDigest(null)
        assertFalse(rig.shares.supported.value)
        assertEquals(emptyList(), rig.shares.offers.value)
        assertEquals(emptyList(), rig.shares.banners.value)
        rig.shares.startOwn("main")
        advanceTimeBy(5_000); runCurrent()
        assertEquals(emptyList(), rig.calls.started)
        assertEquals(emptyMap(), rig.shares.notes.value)
        assertEquals(0, rig.looks)
    }

    @Test
    fun `Share screen is in a session's menu only on a daemon with shares, for one session`() {
        val row = Session(name = "s1", state = "idle")
        fun verbs(share: ((String) -> Unit)?) = SessionVerbs(
            open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, kill = {}, shareScreen = share,
        )
        assertFalse("Share screen" in labelsOf(sessionMenu(row, emptySet(), verbs(null))), "an older daemon: no item")
        var asked: String? = null
        sessionMenu(row, emptySet(), verbs { asked = it }).first { it.label == "Share screen" }.onClick()
        assertEquals("s1", asked)
        assertFalse("Share screen" in labelsOf(sessionMenu(row.copy(name = "b"), setOf("a", "b"), verbs {})), "never for a multi-selection")
    }

    @Test
    fun `a second press of Accept does not race the first`() = runTest {
        val rig = Rig(this, Calls(me).apply { acceptAnswer = { share("accepted", client = me) } })
        rig.calls.list = { listOf(share("live", client = me)) }
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(id)
        rig.shares.accept(id)
        advanceTimeBy(5_000); runCurrent()
        rig.shares.accept(id)
        runCurrent()
        assertEquals(listOf(id), rig.calls.accepted)
        assertEquals(emptyMap(), rig.shares.notes.value)
    }

    @Test
    fun `a lost Accept race closes the card and captures nothing`() = runTest {
        val rig = Rig(this, Calls(me).apply { acceptAnswer = { throw HuginnClient.HuginnException(409, "taken: another client accepted this share") } })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(id)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, rig.looks)
        assertTrue(rig.shares.notes.value[id].orEmpty().isNotBlank())
        rig.shares.onDigest(listOf(share("live", client = "phone-9")))
        assertEquals(emptyList(), rig.shares.offers.value)
    }
}
