package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenLand
import com.silencelen.huginn.ui.Heard
import com.silencelen.huginn.ui.SmallSound
import com.silencelen.huginn.ui.TuneSound.RATE
import com.silencelen.huginn.ui.WorldPiece
import com.silencelen.huginn.ui.WorldSound
import com.silencelen.huginn.ui.buddy.GardenSounds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Small sounds on a computer: each there at once, out of outputs that are open already, and gone softly and soon where it has to go. */
class DeskSmallTest {
    /** An output that plays what it is given as fast as a real one does, and remembers all of it. */
    private class Output(private val opens: Long = 0, private val refuses: Boolean = false, private val says: Boolean = true, private val held: CountDownLatch? = null) {
        val given = ArrayList<Byte>()
        val calls = CopyOnWriteArrayList<String>()
        @Volatile var firstAt = 0L
        @Volatile var most = 0
        private var room = 0
        /** ⚠ Not 0 before anything is played: that far back the count below is too large on a computer that has been up for five days, and a write waited for ever. */
        private var began = System.nanoTime()
        private var sum = 0L
        @Volatile var gone = false

        /** It takes nothing, and does not say so: whoever gives it something waits until it is closed. */
        @Volatile var stuck = false

        /** So many bytes have not been heard yet. */
        private fun waits(): Int {
            val now = System.nanoTime()
            val played = (now - began) * RATE / 1_000_000_000 * 4
            if (played >= sum) { began = now; sum = 0; return 0 }
            return (sum - played).toInt()
        }
        val line: SourceDataLine = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SourceDataLine::class.java)) { _, method, args ->
            if (method.name == "open") held?.await()
            if (stuck && method.name == "write") { while ("close" !in calls) Thread.sleep(1); return@newProxyInstance 0 }
            synchronized(this) {
                when (method.name) {
                    "open" -> { Thread.sleep(opens); if (refuses) throw LineUnavailableException("it is in use"); calls += "open"; assertEquals(2, (args[0] as AudioFormat).channels); room = args[1] as Int; null }
                    "getBufferSize" -> room
                    "available" -> if (says) room - waits() else 0
                    "write" -> {
                        val (bytes, from, many) = Triple(args[0] as ByteArray, args[1] as Int, args[2] as Int)
                        if (gone) return@synchronized 0
                        while (waits() + many > room) Thread.sleep(1)
                        if (firstAt == 0L) firstAt = System.nanoTime()
                        if (waits() == 0) { began = System.nanoTime(); sum = 0 }
                        sum += many
                        most = maxOf(most, waits())
                        for (i in 0 until many) given += bytes[from + i]
                        many
                    }
                    "drain" -> { while (waits() > 0) Thread.sleep(1); calls += "drain"; null }
                    else -> { calls += method.name; null }
                }
            }
        } as SourceDataLine
        fun heard(ear: Int): List<Int> = synchronized(this) { (0 until given.size / 4).map { i -> (given[4 * i + 2 * ear].toInt() and 0xFF) or (given[4 * i + 2 * ear + 1].toInt() shl 8) } }
    }
    private val outputs = CopyOnWriteArrayList<Output>()
    /** None of them opens before [held] is let go: what comes before that is so on a busy machine as well. */
    private fun player(keeps: Long = 60_000, opens: Long = 0, refuses: Boolean = false, held: CountDownLatch? = null) = DeskSmall(keeps) { Output(opens, refuses, held = held).also { outputs += it }.line }
    private fun threads() = Thread.getAllStackTraces().keys.count { it.name == "small-sounds" }
    private fun until(what: String, done: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!done()) { check(System.nanoTime() < end) { "waited 10 s for $what" }; Thread.sleep(1) } }

    /** So long that it can be stopped in the middle, always the same on the left and another one on the right. */
    private fun long(ms: Int) = SmallSound(ShortArray(2 * ms * RATE / 1_000) { if (it % 2 == 0) 10_000 else -6_000 }, 2)

    @Test
    fun `all of it is heard in both ears and as loud as it is asked for`() {
        val small = player()
        val (wide, single) = long(150) to SmallSound(ShortArray(RATE / 10) { (it % 200).toShort() })
        val run = assertNotNull(small.play(wide, 0.5f))
        until("it to be over") { run.heard() == null }
        until("all of it") { outputs[0].calls.contains("drain") }
        assertEquals(wide.samples.size / 2, outputs[0].heard(0).size)
        assertTrue(outputs[0].heard(0).all { it == 5_000 } && outputs[0].heard(1).all { it == -3_000 })
        until("it to be put away") { outputs[0].calls.last() == "flush" }
        val before = outputs[0].given.size / 4
        assertNotNull(small.play(single))
        until("the next") { outputs[0].given.size / 4 == before + single.samples.size }
        assertEquals(single.samples.map { it.toInt() }, outputs[0].heard(0).drop(before))
        assertEquals(outputs[0].heard(0).drop(before), outputs[0].heard(1).drop(before))
        assertEquals(1, outputs.size, "the same output once more, which was open")
        assertEquals(1, outputs[0].calls.count { it == "open" })
    }

    @Test
    fun `it goes softly and is gone within the time it has`() {
        val small = player()
        val run = assertNotNull(small.play(long(3_000)))
        until("some of it") { outputs.isNotEmpty() && outputs[0].given.size / 4 > RATE / 5 }
        val at = System.nanoTime()
        run.fades(80)
        val before = outputs[0].heard(0).size
        until("the end of it") { run.heard() == null }
        assertTrue((System.nanoTime() - at) / 1_000_000 < 2_000, "it was to last two seconds more")
        val left = outputs[0].heard(0)
        // By the sound and not by the clock: a machine with something else to do is late with both. What it has taken already is checked at the end.
        assertTrue(left.size - before <= RATE * 30 / 1_000, "it was given ${(left.size - before) * 1_000 / RATE} ms more")
        val goes = left.takeLastWhile { it < 10_000 }
        assertTrue(goes.size in RATE * 14 / 1_000..RATE * 25 / 1_000, "it goes in ${goes.size * 1_000 / RATE} ms")
        assertTrue(left.zipWithNext().all { (a, b) -> b <= a && a - b < 120 } && goes.last() < 60, "${goes.takeLast(4)}")
        assertNull(run.heard())
        run.stop()
        assertTrue(outputs[0].most <= RATE * 4 * 65 / 1_000, "${outputs[0].most} bytes ahead, which nothing can take back")
    }

    @Test
    fun `an output that does not say how much it holds plays all of it without a gap`() {
        val small = DeskSmall(60_000) { Output(says = false).also { outputs += it }.line }
        val one = long(1_000)
        val at = System.nanoTime()
        assertNotNull(small.play(one))
        until("all of it") { outputs.isNotEmpty() && outputs[0].calls.contains("drain") }
        val took = (System.nanoTime() - at) / 1_000_000
        assertEquals(one.samples.size / 2, outputs[0].heard(0).size)
        assertTrue(took < 1_600, "$took ms for a second of it")
    }

    @Test
    fun `some at once each have an output and there are never more than six`() {
        val held = CountDownLatch(1); val small = player(held = held)
        val runs = List(8) { small.play(long(400)) }
        assertEquals(6, runs.count { it != null })
        held.countDown()
        until("all of them") { runs.filterNotNull().all { it.heard() == null } }
        assertEquals(6, outputs.size)
        assertNotNull(small.play(long(20)), "and then there is room again")
        assertEquals(6, outputs.size)
    }

    @Test
    fun `made ready there are two open before anything is wanted and later they are closed`() {
        val before = threads()
        val small = player(keeps = 80)
        small.ready(true)
        until("two of them") { outputs.size == 2 && outputs.all { "open" in it.calls } }
        Thread.sleep(300)
        assertTrue(outputs.none { "close" in it.calls }, "as long as somebody is there")
        small.ready(false)
        until("them to be closed") { outputs.all { it.calls.last() == "close" } }
        until("their threads to be gone") { threads() <= before }
        assertNotNull(small.play(long(20)), "and whoever wants one after that has one")
        until("it") { outputs.size == 3 && outputs[2].given.isNotEmpty() }
    }

    @Test
    fun `where there is no output nothing is heard and nothing is left`() {
        val before = threads()
        val small = player(refuses = true)
        val run = small.play(long(50))
        until("it to be over") { run?.heard() == null }
        until("its thread to be gone") { threads() <= before }
        // Pulled out in the middle of one.
        val other = player()
        val next = assertNotNull(other.play(long(3_000)))
        until("some of it") { outputs.last().given.isNotEmpty() }
        outputs.last().gone = true
        until("its end") { next.heard() == null }
        assertNull(small.play(SmallSound(ShortArray(0))), "nor is nothing at all")
    }

    @Test
    fun `an output that has been taken away is not asked again and all of it is heard out of another one`() {
        val small = player()
        small.ready(true)
        until("two of them") { outputs.size == 2 && outputs.all { "open" in it.calls } }
        outputs.forEach { it.gone = true }
        repeat(4) { n ->
            val before = outputs.sumOf { it.heard(0).size }
            assertNotNull(small.play(long(50)), "$n")
            until("number $n to be heard") { outputs.sumOf { it.heard(0).size } == before + RATE / 20 }
            until("quiet") { outputs.all { it.calls.last() in setOf("open", "flush", "close") } }
        }
        assertEquals(listOf("close", "close"), outputs.take(2).map { it.calls.last() }, "nobody keeps those")
        assertTrue(outputs.size <= 4, "${outputs.size}")
        // One that is under way goes on nowhere else: whoever has pulled out their headphones has not asked to hear it from the computer itself.
        val run = assertNotNull(small.play(long(2_000)))
        until("some of it") { outputs.any { it.heard(0).size % (RATE / 20) > 0 } }
        outputs.forEach { it.gone = true }
        val given = outputs.sumOf { it.heard(0).size }
        until("its end") { run.heard() == null }
        Thread.sleep(100)
        assertTrue(outputs.sumOf { it.heard(0).size } - given < RATE / 10)
    }

    @Test
    fun `an output that takes nothing and does not say so is given up`() {
        var bad = true
        val small = DeskSmall(60_000) { Output(says = outputs.size % 2 == 0).also { it.stuck = bad; outputs += it }.line }
        val at = System.nanoTime()
        val runs = List(6) { assertNotNull(small.play(long(100))) }
        until("all of them to be given up") { runs.all { it.heard() == null } }
        assertTrue((System.nanoTime() - at) / 1_000_000 >= 500, "${(System.nanoTime() - at) / 1_000_000} ms")
        until("them to be closed") { outputs.all { "close" in it.calls } }
        bad = false
        val next = List(6) { assertNotNull(small.play(long(50)), "$it") }
        until("the next ones") { outputs.sumOf { it.heard(0).size } == 6 * (RATE / 20) }
        until("their end") { next.all { it.heard() == null } }
        // In the middle of one.
        val run = assertNotNull(small.play(long(20_000)))
        until("some of it") { outputs.sumOf { it.heard(0).size } > 6 * (RATE / 20) }
        outputs.forEach { it.stuck = true }
        until("that it is given up") { run.heard() == null }
    }

    @Test
    fun `whoever stops one before its output is open hears nothing of it`() {
        val held = CountDownLatch(1); val small = player(held = held)
        val runs = List(2) { assertNotNull(small.play(long(100))) }
        runs[0].stop()
        runs[1].fades(80)
        assertEquals(listOf(null, null), runs.map { it.heard() })
        held.countDown()
        until("them to be open") { outputs.size == 2 && outputs.all { "open" in it.calls } }
        Thread.sleep(150)
        assertEquals(listOf(0, 0), outputs.map { it.heard(0).size })
        assertNotNull(small.play(long(20)))
        until("the next one") { outputs.sumOf { it.heard(0).size } == RATE / 50 }
    }

    @Test
    fun `an output that takes long to open plays no answer to what was long ago`() {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            fun some() = GardenSounds(object : EndlessPlayer { override suspend fun play(sound: EndlessSound) { awaitCancellation() } }, player(opens = 600)) { _, _ -> long(100) }.also { scope.launch { it.along(MutableStateFlow(BuddyState()), flowOf(true)) } }
            /** As soon as somebody listens. */
            fun GardenSounds.first(piece: WorldPiece) = until("somebody to listen") { outputs.isNotEmpty().also { if (!it) anywhere(Heard(piece)) } }
            val sounds = some()
            sounds.first(WorldPiece.TAP)
            until("it to be open") { outputs.any { "open" in it.calls } }
            Thread.sleep(200)
            assertEquals(0, outputs.sumOf { it.heard(0).size })
            // Now it is open.
            sounds.anywhere(Heard(WorldPiece.TAP))
            until("the next touch") { outputs.sumOf { it.heard(0).size } == RATE / 10 }
            // Something that is there once is worth the wait.
            outputs.clear()
            some().first(WorldPiece.HATCH)
            until("the egg") { outputs.sumOf { it.heard(0).size } >= RATE / 10 }
        } finally { scope.cancel() }
    }

    @Test
    fun `from a click to its sound is no time that anybody hears`() {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val made = CopyOnWriteArrayList<WorldPiece>()
            val sounds = GardenSounds(object : EndlessPlayer { override suspend fun play(sound: EndlessSound) { awaitCancellation() } }, player(opens = 120)) { piece, n -> WorldSound.of(piece, n).also { made += piece } }
            sounds.here(GardenAround(mapOf(GardenLand.HOME to 1f)))
            scope.launch { sounds.follow(flowOf(true)) }
            until("the first ones to be open") { outputs.size == 2 && outputs.all { "open" in it.calls } }
            until("what is wanted here to have been made") { made.count { it == WorldPiece.BOUNCE } == 1 && made.count { it == WorldPiece.CLICK } == 2 }
            val some = ArrayList<Double>()
            repeat(20) { n ->
                until("quiet") { outputs.all { it.calls.last() in setOf("open", "flush") } }
                Thread.sleep(90)
                outputs.forEach { it.firstAt = 0 }
                val at = System.nanoTime()
                sounds.play(if (n % 2 == 0) WorldPiece.BOUNCE else WorldPiece.CLICK)
                until("it") { outputs.any { it.firstAt != 0L } }
                some += (outputs.mapNotNull { it.firstAt.takeIf { at -> at != 0L } }.min() - at) / 1e6
            }
            some.sort()
            println("made: from what they do to the first sample of it ${some[10]} ms, at most ${some.last()}, at least ${some.first()}")
            assertTrue(some[10] < 30, "$some")
            assertEquals(2, outputs.size, "none has to be opened for that")
        } finally { scope.cancel() }
    }
}
