package com.silencelen.huginn.share

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.silencelen.huginn.data.Backoff
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** What outlives a process: the preferences file. [file] set: every disk write also goes there with an fsync, as commit() does. */
class E4Disk(initial: Map<String, Any?> = emptyMap()) {
    @Volatile var map: Map<String, Any?> = HashMap(initial)
    @Volatile var file: File? = null

    @Synchronized fun write(m: Map<String, Any?>) {
        file?.let { f -> FileOutputStream(f).use { out -> out.write(m.toString().toByteArray()); out.fd.sync() } }
        map = HashMap(m)
    }

    @Suppress("UNCHECKED_CAST")
    fun pending(): Set<String> = (map["pending"] as Set<String>?)?.toSet().orEmpty()
}

/** Android's SharedPreferences as PrefsStopStore uses it: commit() writes through; apply() waits for [flush] and is lost by [die]. */
class E4Prefs(private val disk: E4Disk) : SharedPreferences {
    private val mem = HashMap<String, Any?>(disk.map)
    private val queued = ArrayList<Map<String, Any?>>()

    /** commit()'s disk write: true written, false not; it may throw or take its time. */
    @Volatile var onCommit: () -> Boolean = { true }
    val commits = AtomicInteger()
    val applies = AtomicInteger()

    fun flush() = synchronized(this) { queued.lastOrNull()?.let { disk.write(it) }; queued.clear() }

    fun die() = synchronized(this) { queued.clear() }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        synchronized(this) { (mem[key] as MutableSet<String>?) ?: defValues }

    override fun getAll(): MutableMap<String, *> = synchronized(this) { HashMap(mem) }
    override fun getString(key: String?, defValue: String?): String? = synchronized(this) { (mem[key] as String?) ?: defValue }
    override fun getInt(key: String?, defValue: Int): Int = defValue
    override fun getLong(key: String?, defValue: Long): Long = defValue
    override fun getFloat(key: String?, defValue: Float): Float = defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
    override fun contains(key: String?): Boolean = synchronized(this) { mem.containsKey(key) }
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = Edits()

    private inner class Edits : SharedPreferences.Editor {
        private val puts = HashMap<String, Any?>()
        private val removes = HashSet<String>()

        private fun put(key: String?, v: Any?): SharedPreferences.Editor {
            puts[key!!] = v
            return this
        }

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = put(key, value)
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = put(key, values?.toMutableSet())
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = put(key, value)
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = put(key, value)
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = put(key, value)
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = put(key, value)
        override fun remove(key: String?): SharedPreferences.Editor {
            removes += key!!
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            synchronized(this@E4Prefs) { removes += mem.keys }
            return this
        }

        private fun toMemory(): Map<String, Any?> = synchronized(this@E4Prefs) {
            for (k in removes) mem.remove(k)
            mem.putAll(puts)
            HashMap(mem)
        }

        override fun commit(): Boolean {
            commits.incrementAndGet()
            val m = toMemory()
            if (!onCommit()) return false
            synchronized(this@E4Prefs) { queued.clear() }
            disk.write(m)
            return true
        }

        override fun apply() {
            applies.incrementAndGet()
            val m = toMemory()
            synchronized(this@E4Prefs) { queued += m }
        }
    }
}

/** The app context PrefsStopStore asks for its preferences. */
class E4Ctx(private val prefs: SharedPreferences) : ContextWrapper(null) {
    override fun getApplicationContext(): Context = this
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

/** A stop record whose crossing-off runs [onRemove] once, right after the line is gone. */
class E4HookStore : StopStore {
    val ids: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile var onRemove: () -> Unit = {}

    override fun add(id: String) {
        ids += id
    }

    override fun remove(id: String) {
        ids -= id
        val h = onRemove
        onRemove = {}
        h()
    }

    override fun pending(): Set<String> = ids.toSet()
}

/**
 * E4 hostile check, attacks 3 (the persisted store), 4 (its failures) and 5 (the
 * main thread's commit), against the app's own PrefsStopStore over a JVM fake of
 * SharedPreferences. A process end is a new PrefsStopStore over the same disk.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShareStopStoreChecksTest {
    private val time = TestCoroutineScheduler()
    private val rigs = ArrayList<Rig>()
    private val scopes = ArrayList<CoroutineScope>()

    @After fun done() {
        rigs.forEach { it.close() }
        scopes.forEach { it.cancel() }
    }

    private fun rig(store: StopStore, firstDigest: Boolean = true, calls: FakeCalls = FakeCalls()): Rig =
        Rig(context = UnconfinedTestDispatcher(time), store = store, calls = calls, clock = { time.currentTime }, firstDigest = firstDigest)
            .also { rigs += it }

    /** [id] captured here, one frame sent; every end of its projection notes (written down?, stop calls so far). */
    private fun live(r: Rig, written: () -> Boolean, at: MutableList<Pair<Boolean, Int>> = CopyOnWriteArrayList(), id: String = "s1"): FakeProjection {
        r.host.made = { p -> p.onEnd = { r.calls.log += "end:$id"; at += written() to r.calls.count("stop:$id") } }
        r.calls.listed = listOf(bound(id))
        r.shares.accept(id)
        r.shares.consented(id, r.grant)
        assertEquals("one frame", 1, r.calls.count("frame:$id"))
        return r.projection(id)
    }

    private fun step(ms: Long) {
        time.advanceTimeBy(ms)
        time.runCurrent()
    }

    // ---- 3: the persisted store ----

    @Test
    fun `E4-3a a stop left by a dead process for a share appd already ended - sent once, its 404 crosses it off, never again`() {
        val disk = E4Disk()
        val p1 = E4Prefs(disk)
        val old = rig(PrefsStopStore(E4Ctx(p1)))
        old.calls.stopGate = CompletableDeferred()
        live(old, { "s1" in disk.pending() })
        old.shares.stop("s1")
        assertEquals("on disk before the process ends", setOf("s1"), disk.pending())
        p1.die()
        old.close()

        val p2 = E4Prefs(disk)
        val r = rig(PrefsStopStore(E4Ctx(p2)), firstDigest = false)
        r.calls.stopFailures.set(1)
        r.calls.stopCode = 404
        runBlocking { r.shares.reconcileAtStart() }
        assertEquals(1, r.calls.count("stop:s1"))
        p2.flush()
        assertTrue("crossed off on disk", disk.pending().isEmpty())
        step(3_600_000)
        assertEquals("a 404 has landed: never asked again", 1, r.calls.count("stop:s1"))
        assertTrue(r.escaped.isEmpty())
    }

    @Test
    fun `E4-3b a stale stop never touches a new share`() {
        val disk = E4Disk(mapOf("pending" to mutableSetOf("s-old")))
        val p = E4Prefs(disk)
        val r = rig(PrefsStopStore(E4Ctx(p)), firstDigest = false)
        r.shares.onDigest(listOf(offered("s1")))
        assertEquals(1, r.calls.count("stop:s-old"))
        live(r, { "s1" in disk.pending() })
        step(200)
        assertEquals("the new share is never stopped", 0, r.calls.count("stop:s1"))
        assertEquals(setOf("s1"), r.shares.capturing.value)
        assertTrue("frames keep flowing", r.calls.count("frame:s1") >= 2)
        p.flush()
        assertTrue(disk.pending().isEmpty())
    }

    @Test
    fun `E4-3c three hundred stale stops at start-up while a new share starts, on real threads`() {
        repeat(10) { run ->
            val stale = (1..300).map { "old-$it" }
            val disk = E4Disk(mapOf("pending" to stale.toMutableSet()))
            val p = E4Prefs(disk)
            val r = Rig(store = PrefsStopStore(E4Ctx(p)), firstDigest = false).also { rigs += it }
            // appd's list as it is: s1 offered, then bound here from the moment its Accept lands.
            r.calls.listed = listOf(offered("s1"))
            r.calls.accept = { id -> bound(id).also { r.calls.listed = listOf(it) } }
            fun calls(id: String) = r.calls.log.count { it == "stop:$id" }
            val go = CountDownLatch(1)
            val a = thread { go.await(); runBlocking { r.shares.reconcileAtStart() } }
            val b = thread {
                go.await()
                r.shares.onDigest(listOf(offered("s1")))
                r.shares.accept("s1")
                r.shares.consented("s1", r.grant)
            }
            go.countDown()
            a.join(10_000)
            b.join(10_000)
            runBlocking { withTimeout(5_000) { r.calls.firstFrame.await() } }
            eventually(5_000, "run $run: every stale stop asked") { stale.all { calls(it) >= 1 } }
            eventually(5_000, "run $run: every stale stop crossed off") { p.getStringSet("pending", null).orEmpty().isEmpty() }
            stays(150, "run $run: the new share is never stopped and keeps capturing") {
                calls("s1") == 0 && r.shares.capturing.value == setOf("s1")
            }
            assertTrue("run $run: each stale stop once", stale.all { calls(it) == 1 })
            assertTrue(r.escaped.isEmpty())
            r.close()
        }
    }

    /** Guard (documents the bound): one line per share stopped without an answer; nothing expires; appd's first answer clears all. */
    @Test
    fun `E4-3d appd unreachable for an hour then a restart - the store holds one line per share, retried on the ladder, cleared on the first answer`() {
        val disk = E4Disk()
        val calls = FakeCalls().apply { stopBreaks = IOException("unreachable") }
        val p1 = E4Prefs(disk)
        val one = phone(PrefsStopStore(E4Ctx(p1)), calls)
        val ids = (1..20).map { "x$it" }
        for (id in ids) one.stop(id)
        assertEquals(ids.toSet(), disk.pending())
        step(3_600_000)
        val perHour = calls.log.count { it == "stop:x1" }
        println("E4-3d: one unanswered stop is asked $perHour times in an hour (ladder 1-15 s)")
        assertEquals("no growth beyond the shares stopped", ids.toSet(), disk.pending())
        assertTrue("retried on the ladder", perHour > 200)

        p1.die()
        scopes.last().cancel()
        val p2 = E4Prefs(disk)
        val two = phone(PrefsStopStore(E4Ctx(p2)), calls)
        runBlocking { two.reconcileAtStart() }
        step(3_600_000)
        assertEquals("nothing expires", ids.toSet(), p2.getStringSet("pending", null)?.toSet())
        calls.stopBreaks = null
        step(16_000)
        p2.flush()
        assertTrue("the first answers clear it", disk.pending().isEmpty())
        assertTrue(escaped.isEmpty())
    }

    private val escaped = CopyOnWriteArrayList<Throwable>()

    private fun phone(store: StopStore, calls: FakeCalls): PhoneShares {
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(time) + CoroutineExceptionHandler { _, e -> escaped += e })
        scopes += scope
        return PhoneShares(
            scope = scope, calls = calls, host = FakeHost(), clientId = { ME }, clock = { time.currentTime },
            log = {}, lookMs = 10, gapMs = 30, ladder = Backoff::screen, stopStore = store,
        )
    }

    // ---- 4: failures ----

    @Test
    fun `E4-4a commit() false - the stop is still asked, the projection goes once, the failure is said, no crash`() {
        val p = E4Prefs(E4Disk()).apply { onCommit = { false } }
        val r = rig(PrefsStopStore(E4Ctx(p)))
        val proj = live(r, { false })
        r.shares.stop("s1")
        assertEquals(1, r.calls.count("stop:s1"))
        assertEquals(1, proj.ends.get())
        assertTrue(r.lines.any { "could not be written down" in it })
        assertTrue(r.escaped.isEmpty())
    }

    @Test
    fun `E4-4b commit() throws - the stop is still asked, the projection goes once, no crash`() {
        val p = E4Prefs(E4Disk()).apply { onCommit = { throw IllegalStateException("disk gone") } }
        val r = rig(PrefsStopStore(E4Ctx(p)))
        val proj = live(r, { false })
        r.shares.stop("s1")
        assertEquals(1, r.calls.count("stop:s1"))
        assertEquals(1, proj.ends.get())
        assertTrue(r.lines.any { "could not be written down" in it })
        assertTrue(r.escaped.isEmpty())
    }

    @Test
    fun `E4-4c garbage of another type under the key at start-up - no crash, a new Stop is still asked`() {
        val disk = E4Disk(mapOf("pending" to "garbage"))
        val p = E4Prefs(disk)
        val r = rig(PrefsStopStore(E4Ctx(p)), firstDigest = false)
        runBlocking { r.shares.reconcileAtStart() }
        r.shares.onDigest(listOf(offered()))
        val proj = live(r, { false })
        r.shares.stop("s1")
        assertEquals(1, r.calls.count("stop:s1"))
        assertEquals(1, proj.ends.get())
        assertTrue(r.escaped.isEmpty())
        println("E4-4c: after the Stop the disk holds ${disk.map["pending"]}; lines: ${r.lines.filter { "written down" in it }}")
    }

    @Test
    fun `E4-4d a null inside the written set at start-up - no throw, and the other stop written down is still asked`() {
        val set = LinkedHashSet<String?>().apply { add(null); add("s-old") }
        @Suppress("UNCHECKED_CAST")
        val disk = E4Disk(mapOf("pending" to (set as MutableSet<String>)))
        val r = rig(PrefsStopStore(E4Ctx(E4Prefs(disk))), firstDigest = false)
        var thrown: Throwable? = null
        try {
            runBlocking { r.shares.reconcileAtStart() }
        } catch (e: Throwable) {
            thrown = e
        }
        try {
            r.shares.onDigest(listOf(offered()))
        } catch (e: Throwable) {
            thrown = thrown ?: e
        }
        assertEquals("the other stop is asked", 1, r.calls.count("stop:s-old"))
        assertNull("nothing thrown out of the start-up", thrown)
    }

    @Test
    fun `E4-4e the crossing-off lost with the process - the next process sends the stop once more, its 404 is harmless`() {
        val disk = E4Disk()
        val p1 = E4Prefs(disk)
        val old = rig(PrefsStopStore(E4Ctx(p1)))
        live(old, { "s1" in disk.pending() })
        old.shares.stop("s1")
        assertEquals("landed in the old process", 1, old.calls.count("stop:s1"))
        p1.die()
        old.close()
        assertEquals("the crossing-off never reached the disk", setOf("s1"), disk.pending())

        val p2 = E4Prefs(disk)
        val r = rig(PrefsStopStore(E4Ctx(p2)), firstDigest = false)
        r.calls.stopFailures.set(1)
        r.calls.stopCode = 404
        runBlocking { r.shares.reconcileAtStart() }
        r.shares.onDigest(listOf(offered("s2")))
        val proj = live(r, { false }, id = "s2")
        step(60_000)
        assertEquals("sent once more", 1, r.calls.count("stop:s1"))
        assertEquals("a new share captures on", setOf("s2"), r.shares.capturing.value)
        assertEquals(0, r.calls.count("stop:s2"))
        assertEquals(0, proj.ends.get())
        p2.flush()
        assertTrue(disk.pending().isEmpty())
    }

    @Test
    fun `E4-4f a second ask between appd's answer and the latch's landed mark leaves no stale line`() {
        val store = E4HookStore()
        val r = rig(store)
        val proj = live(r, { "s1" in store.ids })
        // The answer's crossing-off is done and the call is not marked landed yet: another path asks now.
        store.onRemove = { r.shares.stop("s1") }
        r.shares.stop("s1")
        assertEquals(1, r.calls.count("stop:s1"))
        assertEquals(1, proj.ends.get())
        assertEquals("the stop landed: nothing left for the next process", emptySet<String>(), store.pending())
    }

    // ---- 5: the main thread's commit ----

    @Test
    fun `E4-5a the Stop's commit on the calling thread - measured with a real fsync'd file`() {
        val dir = Files.createTempDirectory("e4-commit").toFile()
        try {
            val stopNs = ArrayList<Long>()
            val addNs = ArrayList<Long>()
            repeat(30) { i ->
                val disk = E4Disk().apply { file = File(dir, "stops-$i.xml") }
                val p = E4Prefs(disk)
                val store = PrefsStopStore(E4Ctx(p))
                val r = rig(store)
                live(r, { "s1" in disk.pending() })
                val t0 = System.nanoTime()
                r.shares.stop("s1")
                stopNs += System.nanoTime() - t0
                val t1 = System.nanoTime()
                store.add("other-$i")
                addNs += System.nanoTime() - t1
                r.close()
            }
            fun ms(v: List<Long>) = v.sorted().let { s -> "median ${s[s.size / 2] / 1e6} ms, p90 ${s[s.size * 9 / 10] / 1e6} ms, max ${s.last() / 1e6} ms" }
            println("E4-5a: stop() on the calling thread: ${ms(stopNs)}; one commit: ${ms(addNs)}")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `E4-5b a stalled disk holds the Stop's thread, and Android's onStop on another thread, for the whole stall`() {
        val p = E4Prefs(E4Disk())
        val r = Rig(store = PrefsStopStore(E4Ctx(p))).also { rigs += it }
        r.host.made = { q -> q.onEnd = { r.calls.log += "end:s1" } }
        r.calls.listed = listOf(bound())
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        runBlocking { withTimeout(5_000) { r.calls.firstFrame.await() } }
        val inCommit = CountDownLatch(1)
        p.onCommit = { inCommit.countDown(); Thread.sleep(400); true }
        var mainMs = 0L
        var stopMs = 0L
        val main = thread { val t = System.nanoTime(); r.shares.stop("s1"); mainMs = (System.nanoTime() - t) / 1_000_000 }
        assertTrue(inCommit.await(5, TimeUnit.SECONDS))
        val android = thread { val t = System.nanoTime(); r.host.onStops.getValue("s1").invoke(); stopMs = (System.nanoTime() - t) / 1_000_000 }
        main.join(5_000)
        android.join(5_000)
        println("E4-5b: a 400 ms commit held the Stop's thread $mainMs ms and Android's onStop $stopMs ms")
        assertTrue("the Stop waits for the disk", mainMs >= 400)
        assertTrue("onStop waits behind it", stopMs >= 250)
        assertEquals(listOf("stop:s1", "end:s1"), r.calls.log.filter { it == "stop:s1" || it == "end:s1" })
    }
}
