package com.silencelen.huginn.share

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.FrameSend
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import com.silencelen.huginn.data.ShareClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.fail

const val ME = "phone-1"

fun offered(id: String = "s1", kind: String = "watch") =
    Share(id = id, session = "build", kind = kind, reason = "check the layout", state = "offered")

fun bound(id: String = "s1", to: String = ME, state: String = "accepted", kind: String = "watch") =
    Share(id = id, session = "build", kind = kind, state = state, client = ShareClient(to, "android", "Phone"))

/** appd as the phone sees it: every call is written down, in order. */
class FakeCalls : ShareCalls {
    val log = CopyOnWriteArrayList<String>()
    @Volatile var listed: List<Share> = emptyList()
    @Volatile var accept: (String) -> Share = { bound(it) }
    @Volatile var acceptGate: CompletableDeferred<Unit>? = null
    /** Stop calls that fail (500) before one lands. */
    val stopFailures = AtomicInteger(0)
    @Volatile var stopCode = 500
    @Volatile var frame: FrameSend = FrameSend.Sent

    /** A stop call waits for this once it is written down (on its way); never completed: the process ends first. */
    @Volatile var stopGate: CompletableDeferred<Unit>? = null

    /** A stop call that throws at once, not an HTTP answer (a broken client). */
    @Volatile var stopBreaks: Throwable? = null

    /** Runs as a stop call starts, before [log] has it: a test pauses the call there (on its way, not made yet). */
    @Volatile var beforeStop: () -> Unit = {}

    /** An upload waits for this once it is written down (in flight); [frameHeld] holds it through a cancellation. */
    @Volatile var frameGate: CompletableDeferred<Unit>? = null
    @Volatile var frameHeld = false

    /** Uploads waiting at [frameGate] now: an upload in flight, whichever frame it carries. */
    val atGate = AtomicInteger()

    /** The list of shares has no answer. */
    @Volatile var sharesFail = false

    /** Completed by the first frame and the first stop call: a test waits on these, never on a clock. */
    val firstFrame = CompletableDeferred<Unit>()
    val firstStop = CompletableDeferred<Unit>()

    fun count(prefix: String) = log.count { it.startsWith(prefix) }

    override suspend fun shares(): List<Share> {
        log += "shares"
        if (sharesFail) throw java.io.IOException("no answer")
        return listed
    }
    override suspend fun acceptShare(id: String, target: String, name: String?, kind: String?): Share {
        log += "accept:$id"
        acceptGate?.await()
        return accept(id)
    }
    override suspend fun declineShare(id: String): Share { log += "decline:$id"; return Share(id = id, state = "declined") }
    override suspend fun stopShare(id: String): Share {
        beforeStop()
        log += "stop:$id"
        firstStop.complete(Unit)
        stopBreaks?.let { throw it }
        stopGate?.await()
        if (stopFailures.getAndDecrement() > 0) throw HuginnClient.HuginnException(stopCode, "no")
        return Share(id = id, state = "ended")
    }
    override suspend fun startShare(session: String, target: String, name: String?, kind: String?): Share {
        log += "start:$session"
        return bound("own-1")
    }
    override suspend fun sendShareFrame(id: String, frame: EncodedFrame, seq: Long, at: Long): FrameSend {
        log += "frame:$id:$seq"
        firstFrame.complete(Unit)
        frameGate?.let { g ->
            atGate.incrementAndGet()
            try {
                if (frameHeld) withContext(NonCancellable) { g.await() } else g.await()
            } finally {
                atGate.decrementAndGet()
            }
        }
        return this.frame
    }
}

/**
 * One projection: counts the looks, and once it has ended (the app's own end,
 * or Android's) its grabber answers [ScreenGrabber.ENDED] without reading, as
 * ScreenProjection's does. [onEnd] sees every end the app makes.
 */
class FakeProjection(val key: String) : Projection {
    val looks = AtomicInteger()
    val lookedAfterEnd = AtomicInteger()
    @Volatile override var ended = false
    @Volatile var broken = false
    @Volatile var onEnd: () -> Unit = {}

    /** Every end the app makes (it must make one). */
    val ends = AtomicInteger()

    /** While set, a look waits for it mid-grab, after completing [holding]. */
    @Volatile var hold: CompletableDeferred<Unit>? = null
    val holding = CompletableDeferred<Unit>()
    private val n = AtomicInteger()

    override fun grabber() = ScreenGrabber {
        hold?.let { h -> holding.complete(Unit); h.await() }
        if (ended) { lookedAfterEnd.incrementAndGet(); return@ScreenGrabber ScreenGrabber.ENDED }
        if (broken) error("the projection is gone")
        looks.incrementAndGet()
        val i = n.incrementAndGet()
        object : ScreenLook {
            override val thumbHash = i.toLong()
            override val at = 1_000L + i
            override fun encode(longEdge: Int, maxBytes: Int) = EncodedFrame(ByteArray(16), "image/jpeg", 160, 90)
        }
    }

    override fun end() {
        ends.incrementAndGet()
        onEnd()
        ended = true
    }
}

/** Android as the controller sees it: the notification permission, its consent dialog and the capture service. */
class FakeHost : ShareHost {
    val events = CopyOnWriteArrayList<String>()
    val projections = ConcurrentHashMap<String, FakeProjection>()
    val onStops = ConcurrentHashMap<String, () -> Unit>()
    @Volatile var gives = true

    /** The fake permission check: may this app post notifications (Android 13+)? */
    @Volatile var notifications = true

    /** The fake state checks: notifications off for the app (any API level), the share channel blocked (importance NONE). */
    @Volatile var appOff = false
    @Volatile var channelBlocked = false

    /** Sees each projection as it is made, before the controller gets it. */
    @Volatile var made: (FakeProjection) -> Unit = {}

    override fun notifyBlock(): NotifyBlock = NotifyBlock.of(permission = notifications, appOn = !appOff, channelOn = !channelBlocked)

    override fun askNotifications(key: String) { events += "notifications:$key" }

    override fun openNotificationSettings(channel: Boolean) { events += if (channel) "settings:channel" else "settings:app" }

    override fun askConsent(key: String) { events += "consent:$key" }

    override fun project(key: String, session: String, grant: Grant, onStop: () -> Unit, ready: (Projection?) -> Unit) {
        events += "service:$key"
        if (!gives) { ready(null); return }
        val p = FakeProjection(key)
        made(p)
        projections[key] = p
        onStops[key] = onStop
        events += "projection:$key"
        ready(p)
    }
}

/**
 * One phone. [context] is where its coroutines run (real threads by default;
 * a test dispatcher makes every step happen on the test's own thread); [store]
 * is its stop record (one store over two rigs plays a process end); [line]
 * sees each log line as it is written.
 */
class Rig(
    kind: String = "watch",
    context: CoroutineContext = Dispatchers.Default,
    val store: StopStore = MemoryStopStore(),
    val calls: FakeCalls = FakeCalls(),
    clock: (() -> Long)? = null,
    firstDigest: Boolean = true,
    line: (String) -> Unit = {},
) {
    /** Errors that escaped a coroutine: on a phone, a crash. */
    val escaped = CopyOnWriteArrayList<Throwable>()
    val scope = CoroutineScope(SupervisorJob() + context + CoroutineExceptionHandler { _, e -> escaped += e })
    val host = FakeHost()
    val lines = CopyOnWriteArrayList<String>()
    val shares = PhoneShares(
        scope = scope,
        calls = calls,
        host = host,
        clientId = { ME },
        clientName = { "Phone" },
        watchLive = { true },
        clock = clock ?: { System.nanoTime() / 1_000_000 },
        log = { lines += it; line(it) },
        lookMs = 10,
        gapMs = 30,
        ladder = { 20L },
        stopStore = store,
    )
    val grant = Grant(-1, null)

    init {
        if (firstDigest) shares.onDigest(listOf(offered(kind = kind)))
    }

    fun projection(key: String = "s1"): FakeProjection = host.projections[key] ?: run { fail("no projection for $key"); error("") }

    fun close() = scope.cancel()
}

/** Waits up to [ms] for [what] (the capture runs on real threads). */
fun eventually(ms: Long = 3_000, what: String = "the condition", check: () -> Boolean) {
    val until = System.currentTimeMillis() + ms
    while (!check()) {
        if (System.currentTimeMillis() > until) fail("timed out waiting for $what")
        Thread.sleep(5)
    }
}

/** Nothing more happens for [ms]: a negative check holds over time, not only at one instant. */
fun stays(ms: Long = 250, what: String, check: () -> Boolean) {
    val until = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < until) {
        if (!check()) fail(what)
        Thread.sleep(5)
    }
}

/** A stop record that keeps every write too, and can be made to fail. Shared by two rigs, it plays a process end. */
class KeptStore : StopStore {
    val ids: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val added = CopyOnWriteArrayList<String>()
    @Volatile var breaks: Throwable? = null

    override fun add(id: String) {
        breaks?.let { throw it }
        added += id
        ids += id
    }

    override fun remove(id: String) {
        ids -= id
    }

    /** A copy that never throws while a stop is crossed off meanwhile (toSet() of one id reads size, then next()). */
    override fun pending(): Set<String> = HashSet(ids)
}
