package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.FrameSend
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import com.silencelen.huginn.data.ShareClient
import java.awt.image.BufferedImage
import java.util.Collections

/** The fakes the share tests drive DesktopShares with: a daemon, screens, a counting grabber. */

const val ME = "desk-1"
const val SID = "0b6f4c1e-0000-4000-8000-00000000abcd"

fun share(state: String, client: String? = null, kind: String = "watch", sid: String = SID, session: String = "main") = Share(
    id = sid, session = session, requestedAt = 5, kind = kind, reason = "to see the build", state = state,
    client = client?.let { ShareClient(it, "desktop", "pc") }, target = client?.let { "screen" },
)

/** A daemon. Every list is safe to touch from the IO threads a quit uses. */
class FakeCalls(val me: String = ME) : ShareCalls {
    val accepted: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val declined: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val stopped: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val started: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val frames: MutableList<Long> = Collections.synchronizedList(mutableListOf())
    @Volatile var listCalls = 0
    var list: () -> List<Share> = { emptyList() }
    var acceptAnswer: suspend (String) -> Share = { share("accepted", client = me, sid = it) }
    var stopAnswer: suspend (String) -> Share = { Share(id = it, state = "ended") }
    var frameAnswer: () -> FrameSend = { FrameSend.Sent }
    var startKind = "watch"

    override suspend fun shares(): List<Share> { listCalls++; return list() }
    override suspend fun acceptShare(id: String, target: String, name: String?, kind: String?): Share {
        accepted += id; return acceptAnswer(id)
    }
    override suspend fun declineShare(id: String): Share { declined += id; return Share(id = id, state = "declined") }
    override suspend fun stopShare(id: String): Share { stopped += id; return stopAnswer(id) }
    override suspend fun startShare(session: String, target: String, name: String?, kind: String?): Share {
        started += session
        return share("accepted", client = me, kind = startKind, sid = "own-1", session = session)
    }
    override suspend fun sendShareFrame(id: String, frame: EncodedFrame, seq: Long, at: Long): FrameSend {
        frames += seq; return frameAnswer()
    }
}

/** A grabber whose every look is a changed screen (the worst case for "no frame after"), counted. */
class CountingGrabber(private val before: () -> Unit = {}) {
    @Volatile var looks = 0
    private var n = 0L
    fun grabber(): ScreenGrabber = ScreenGrabber {
        before()
        looks++
        val h = ++n
        object : ScreenLook {
            override val thumbHash = h
            override val at = 1L
            override fun encode(longEdge: Int, maxBytes: Int) = EncodedFrame(ByteArray(10), "image/jpeg", 16, 9)
        }
    }
}

/** A screen: [reads] counts the times it was read. */
class FakeScreen(override val id: String, override val bounds: ScreenBox) : ScreenDevice {
    @Volatile var reads = 0
    override fun capture(): BufferedImage {
        reads++
        return BufferedImage(64, 36, BufferedImage.TYPE_INT_RGB)
    }
}

/** The screens this computer has; change [devices] to plug, unplug or re-order them. */
class FakeDesk(@Volatile var devices: List<FakeScreen>) : ScreenSource {
    override fun screens(): List<ScreenDevice> = devices
}

val LEFT = ScreenBox(0, 0, 2560, 1440)
val RIGHT = ScreenBox(2560, 0, 1920, 1080)
