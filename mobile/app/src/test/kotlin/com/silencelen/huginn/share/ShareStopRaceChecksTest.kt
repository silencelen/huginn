package com.silencelen.huginn.share

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** A projection like ScreenProjection: a look runs under its lock (LookGuard), and its end takes that lock. */
class E4LockedProjection : Projection {
    val lock = Any()
    @Volatile var holdNext = false
    val grabbing = CountDownLatch(1)
    val letGo = CountDownLatch(1)
    val ends = AtomicInteger()
    @Volatile var onEnd: () -> Unit = {}
    @Volatile private var over = false
    private val n = AtomicInteger()
    override val ended: Boolean get() = over

    override fun grabber() = ScreenGrabber {
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (over) {
                    ScreenGrabber.ENDED
                } else {
                    if (holdNext) {
                        grabbing.countDown()
                        letGo.await(20, TimeUnit.SECONDS)
                    }
                    val i = n.incrementAndGet()
                    object : ScreenLook {
                        override val thumbHash = i.toLong()
                        override val at = 1_000L + i
                        override fun encode(longEdge: Int, maxBytes: Int) = EncodedFrame(ByteArray(16), "image/jpeg", 160, 90)
                    }
                }
            }
        }
    }

    override fun end() {
        synchronized(lock) {
            over = true
            ends.incrementAndGet()
            onEnd()
        }
    }
}

class E4LockHost : ShareHost {
    val projections = ConcurrentHashMap<String, E4LockedProjection>()
    val onStops = ConcurrentHashMap<String, () -> Unit>()
    override fun notifyBlock(): NotifyBlock = NotifyBlock.NONE
    override fun askNotifications(key: String) = Unit
    override fun openNotificationSettings(channel: Boolean) = Unit
    override fun askConsent(key: String) = Unit
    override fun project(key: String, session: String, grant: Grant, onStop: () -> Unit, ready: (Projection?) -> Unit) {
        val p = E4LockedProjection()
        projections[key] = p
        onStops[key] = onStop
        ready(p)
    }
}

/** A stop record whose add (the commit) can be held: the writer then holds PhoneShares' new lock. */
class E4SlowStore : StopStore {
    val added = CopyOnWriteArrayList<String>()
    private val ids = ConcurrentHashMap.newKeySet<String>()
    @Volatile var gate: CountDownLatch? = null
    val inAdd = CountDownLatch(1)

    override fun add(id: String) {
        inAdd.countDown()
        gate?.await(20, TimeUnit.SECONDS)
        added += id
        ids += id
    }

    override fun remove(id: String) {
        ids -= id
    }

    override fun pending(): Set<String> = ids.toSet()
}

/**
 * The outer bound of every wait below that returns on its event (a frame captured, a thread blocked, a stop asked,
 * a join): sized for a loaded host. A healthy run never waits for it; on 12-04 a full Gradle run on a busy host
 * timed out at a flat 5 s waiting for two frames of a real capture thread.
 */
internal const val EVENT_MS = 30_000L

/** Null while none of [ts] is stuck; else where each stuck one stands (a cycle shows as two BLOCKED threads). */
internal fun deadlocked(vararg ts: Thread): String? = ts.filter { it.isAlive && it.state == Thread.State.BLOCKED }
    .takeIf { it.size >= 2 }
    ?.joinToString("; ") { t -> "${t.name} BLOCKED at ${t.stackTrace.take(4).joinToString(" < ")}" }

/**
 * No cycle among [ts]: waits for the moment two of them are not BLOCKED at once. Two threads BLOCKED at one instant is
 * what a loaded host shows while a chain of waits unwinds (the one that won a monitor is still marked BLOCKED a while);
 * a real cycle never leaves that state, so it fails at the bound, a generous one.
 */
internal fun settlesUnstuck(what: String, ms: Long = EVENT_MS, vararg ts: Thread) = eventually(ms, what) { deadlocked(*ts) == null }

/**
 * The deadlock finder of the stop guards, on threads that wait for other threads' monitors: a chain of waits is not a
 * cycle, however many of its threads show BLOCKED at the instant it is read.
 */
class DeadlockFinderChecksTest {
    private fun blockedOn(m: Any, name: String): Thread = thread(name = name, isDaemon = true) { synchronized(m) { } }

    private fun holder(m: Any, name: String, held: CountDownLatch, release: CountDownLatch): Thread = thread(name = name, isDaemon = true) {
        synchronized(m) { held.countDown(); release.await(EVENT_MS, TimeUnit.MILLISECONDS) }
    }

    /** Two threads each waiting for a monitor a THIRD thread holds, which lets go a while later: no cycle, and the check says so. */
    @Test
    fun `two threads blocked on monitors others hold are no cycle once the chain unwinds`() {
        val m1 = Any(); val m2 = Any()
        val h1 = CountDownLatch(1); val h2 = CountDownLatch(1); val rel = CountDownLatch(1)
        holder(m1, "h1", h1, rel); holder(m2, "h2", h2, rel)
        assertTrue(h1.await(EVENT_MS, TimeUnit.MILLISECONDS) && h2.await(EVENT_MS, TimeUnit.MILLISECONDS))
        val a = blockedOn(m1, "a"); val b = blockedOn(m2, "b")
        eventually(EVENT_MS, "both blocked") { a.state == Thread.State.BLOCKED && b.state == Thread.State.BLOCKED }
        assertTrue("at that instant both show BLOCKED", deadlocked(a, b) != null)
        thread(isDaemon = true) { Thread.sleep(200); rel.countDown() }
        settlesUnstuck("the chain unwinds", EVENT_MS, a, b)
    }

    /** A real cycle (each holds one monitor and wants the other's) never settles. */
    @Test
    fun `two threads each holding what the other wants never settle`() {
        val m1 = Any(); val m2 = Any()
        val both = CountDownLatch(2)
        fun cross(first: Any, second: Any, name: String) = thread(name = name, isDaemon = true) {
            synchronized(first) { both.countDown(); both.await(EVENT_MS, TimeUnit.MILLISECONDS); synchronized(second) { } }
        }
        val a = cross(m1, m2, "a"); val b = cross(m2, m1, "b")
        eventually(EVENT_MS, "both blocked") { a.state == Thread.State.BLOCKED && b.state == Thread.State.BLOCKED }
        val failed = runCatching { settlesUnstuck("a cycle", 400, a, b) }.exceptionOrNull()
        assertTrue("a cycle must not settle", failed is AssertionError)
    }
}

/**
 * E4 hostile check, attacks 1 (lock order) and 2 (exactly once), on real threads.
 */
class ShareStopRaceChecksTest {
    private fun waitState(t: Thread, what: String) = eventually(EVENT_MS, what) { t.state == Thread.State.BLOCKED || t.state == Thread.State.WAITING || t.state == Thread.State.TIMED_WAITING }

    private class Phone(val shares: PhoneShares, val host: E4LockHost, val calls: FakeCalls, val store: E4SlowStore, val scope: CoroutineScope, val escaped: List<Throwable>)

    /** One phone capturing s1, its first frame sent; [prime] sees its calls before the capture starts. */
    private fun phone(prime: (FakeCalls) -> Unit = {}): Phone {
        val escaped = CopyOnWriteArrayList<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> escaped += e })
        val host = E4LockHost()
        val calls = FakeCalls()
        val store = E4SlowStore()
        val shares = PhoneShares(
            scope = scope, calls = calls, host = host, clientId = { ME }, log = {}, lookMs = 10, gapMs = 30, ladder = { 20L }, stopStore = store,
        )
        shares.onDigest(listOf(offered()))
        calls.listed = listOf(bound())
        host.projections.clear()
        prime(calls)
        shares.accept("s1")
        shares.consented("s1", Grant(-1, null))
        runBlocking { withTimeout(EVENT_MS) { calls.firstFrame.await() } }
        return Phone(shares, host, calls, store, scope, escaped)
    }

    /** Guard: a cycle here would hang a thread past the bound (or show in the JVM's deadlock finder). */
    @Test
    fun `E4-1a guard - Stop on main, the capture blocked mid-grab under the projection's lock, a slow write, Android's onStop during the release - no cycle`() {
        repeat(10) { run ->
            val ph = phone()
            val p = ph.host.projections.getValue("s1")
            p.onEnd = { ph.calls.log += "end:s1" }
            p.holdNext = true
            assertTrue("run $run: mid-grab", p.grabbing.await(EVENT_MS, TimeUnit.MILLISECONDS))
            ph.store.gate = CountDownLatch(1)
            val main = thread(name = "main") { ph.shares.stop("s1") }
            assertTrue(ph.store.inAdd.await(EVENT_MS, TimeUnit.MILLISECONDS))
            val binder = thread(name = "huginn-share") { ph.host.onStops.getValue("s1").invoke() }
            waitState(binder, "run $run: onStop waits on the stop being written")
            assertNull(deadlocked(main, binder))
            ph.store.gate!!.countDown()
            // The Stop now lets the projection go and waits for the look in progress (its lock).
            eventually(EVENT_MS, "run $run: the stop is asked") { ph.calls.count("stop:s1") == 1 }
            settlesUnstuck("run $run: no two of them stuck", EVENT_MS, main, binder)
            p.letGo.countDown()
            main.join(EVENT_MS)
            binder.join(EVENT_MS)
            assertTrue("run $run: the Stop finished", !main.isAlive)
            assertTrue("run $run: onStop finished", !binder.isAlive)
            eventually(EVENT_MS, "run $run: the capture ended") { ph.shares.capturing.value.isEmpty() }
            assertEquals("run $run", 1, p.ends.get())
            assertEquals("run $run", listOf("stop:s1", "end:s1"), ph.calls.log.filter { it == "stop:s1" || it == "end:s1" })
            assertTrue(ph.escaped.isEmpty())
            ph.scope.cancel()
        }
    }

    /** Guard: the capture's own end (its thread asks and releases) against the service going away on main, with an upload held and a slow write. */
    @Test
    fun `E4-1b guard - the capture's own end and the service going away, with an upload in flight and a slow write - no cycle`() {
        repeat(10) { run ->
            val ph = phone()
            val upload = CompletableDeferred<Unit>()
            ph.calls.frameHeld = true
            ph.calls.frameGate = upload
            serviceGoesAway(ph, upload, "run $run")
        }
    }

    /**
     * E4-1b's failure in the desktop 2.19.0 gate, deterministic: the upload gate
     * is set the moment the first frame goes out, before that upload looks for
     * it (the order a loaded host gives when the test's thread, woken by that
     * frame, runs first). The FIRST upload is then the one held in flight.
     */
    @Test
    fun `E4-1b guard with the upload gate set as the first frame goes - the first upload is the one in flight`() {
        val upload = CompletableDeferred<Unit>()
        val ph = phone { calls -> calls.firstFrame.invokeOnCompletion { calls.frameHeld = true; calls.frameGate = upload } }
        serviceGoesAway(ph, upload, "first upload held")
    }

    /**
     * E4-1b once [upload] holds the capture's uploads: the service goes away with one in flight and a slow write.
     * In flight = waiting at the gate, whichever frame it carries: a gate set after the first frame went out can
     * catch that frame's own upload, and then no second upload ever comes.
     */
    private fun serviceGoesAway(ph: Phone, upload: CompletableDeferred<Unit>, run: String) {
        val p = ph.host.projections.getValue("s1")
        val writtenAtEnd = CopyOnWriteArrayList<Boolean>()
        p.onEnd = { ph.calls.log += "end:s1"; writtenAtEnd += "s1" in ph.store.added }
        eventually(EVENT_MS, "$run: an upload in flight") { ph.calls.atGate.get() >= 1 }
        ph.store.gate = CountDownLatch(1)
        val main = thread(name = "main") { ph.shares.endHere("the capture service ended") }
        assertTrue(ph.store.inAdd.await(EVENT_MS, TimeUnit.MILLISECONDS))
        val binder = thread(name = "huginn-share") { ph.host.onStops.getValue("s1").invoke() }
        val again = thread(name = "notification") { ph.shares.stop("s1") }
        waitState(binder, "$run: onStop waits")
        waitState(again, "$run: the press waits")
        ph.store.gate!!.countDown()
        upload.complete(Unit)
        main.join(EVENT_MS)
        binder.join(EVENT_MS)
        again.join(EVENT_MS)
        assertTrue("$run: all finished", !main.isAlive && !binder.isAlive && !again.isAlive)
        eventually(EVENT_MS, "$run: the capture ended") { ph.shares.capturing.value.isEmpty() }
        assertEquals(run, 1, p.ends.get())
        assertEquals("$run: written down before the release", listOf(true), writtenAtEnd.toList())
        eventually(EVENT_MS, "$run: the stop call") { ph.calls.count("stop:s1") == 1 }
        stays(100, "$run: one stop call") { ph.calls.count("stop:s1") == 1 }
        assertTrue(ph.escaped.isEmpty())
        ph.scope.cancel()
    }

    private enum class Path { NOTIFY, IN_APP, REVOKE, DAEMON, DEATH, FAIL }

    private fun act(r: Rig, p: FakeProjection, path: Path) {
        when (path) {
            Path.NOTIFY, Path.IN_APP -> r.shares.stop("s1")
            Path.REVOKE -> {
                p.ended = true
                r.host.onStops.getValue("s1").invoke()
            }
            Path.DAEMON -> {
                r.calls.listed = emptyList()
                r.shares.onDigest(listOf(bound(state = "ended")))
            }
            Path.DEATH -> p.ended = true
            Path.FAIL -> p.broken = true
        }
    }

    @Test
    fun `E4-2 every pair of ends racing on real threads - one release, at most one stop call, and asked and written first`() {
        val pairs = listOf(
            Path.NOTIFY to Path.IN_APP, Path.NOTIFY to Path.REVOKE, Path.NOTIFY to Path.DAEMON, Path.NOTIFY to Path.DEATH,
            Path.NOTIFY to Path.FAIL, Path.IN_APP to Path.REVOKE, Path.IN_APP to Path.DAEMON, Path.IN_APP to Path.DEATH,
            Path.REVOKE to Path.DAEMON, Path.REVOKE to Path.DEATH, Path.REVOKE to Path.FAIL, Path.DAEMON to Path.DEATH,
            Path.DAEMON to Path.FAIL,
        )
        val bad = CopyOnWriteArrayList<String>()
        var maxWrites = 0
        for ((a, b) in pairs) repeat(15) { i ->
            val store = KeptStore()
            val r = Rig(store = store)
            try {
                val at = CopyOnWriteArrayList<Pair<Boolean, Int>>()
                r.host.made = { q -> q.onEnd = { r.calls.log += "end:s1"; at += ("s1" in store.added) to r.calls.count("stop:s1") } }
                r.calls.listed = listOf(bound())
                r.shares.accept("s1")
                r.shares.consented("s1", r.grant)
                runBlocking { withTimeout(EVENT_MS) { r.calls.firstFrame.await() } }
                val p = r.projection()
                val go = CountDownLatch(1)
                val t1 = thread { go.await(); act(r, p, a) }
                val t2 = thread { go.await(); act(r, p, b) }
                go.countDown()
                t1.join(EVENT_MS)
                t2.join(EVENT_MS)
                if (t1.isAlive || t2.isAlive) bad += "$a x $b run $i: hung (${deadlocked(t1, t2)})"
                eventually(EVENT_MS, "$a x $b run $i: released") { p.ends.get() >= 1 && r.shares.capturing.value.isEmpty() }
                // The person's stop lands; its call may be made a moment after the release, on the thread of
                // another path whose call was on its way (PhoneSharesStopOrderRepeatTest shows one, deterministic).
                if (Path.DAEMON !in setOf(a, b)) {
                    eventually(EVENT_MS, "$a x $b run $i: the stop lands") { store.pending().isEmpty() && r.calls.count("stop:s1") >= 1 }
                }
                Thread.sleep(80)
                val stops = r.calls.count("stop:s1")
                maxWrites = maxOf(maxWrites, store.added.count { it == "s1" })
                if (p.ends.get() != 1) bad += "$a x $b run $i: ${p.ends.get()} releases"
                if (stops > 1) bad += "$a x $b run $i: $stops stop calls"
                if (Path.DAEMON !in setOf(a, b)) {
                    if (stops != 1) bad += "$a x $b run $i: $stops stop calls (the person's Stop)"
                    if (at.firstOrNull()?.first != true) bad += "$a x $b run $i: released before the stop was written down (${at.toList()})"
                }
                if (r.escaped.isNotEmpty()) bad += "$a x $b run $i: escaped ${r.escaped}"
            } finally {
                r.close()
            }
        }
        println("E4-2: most writes of one stop in a run: $maxWrites")
        assertEquals("", bad.joinToString("\n"))
    }
}
