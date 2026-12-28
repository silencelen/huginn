package com.silencelen.huginn.desktop

import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.TuneSound
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** What has no end, on a computer: never more of it ahead than has to be, softly begun and ended, and nothing left when nobody listens. */
class DeskAirTest {
    private val calls = CopyOnWriteArrayList<String>()
    private val given = CopyOnWriteArrayList<List<Short>>()
    @Volatile private var format: AudioFormat? = null
    @Volatile private var room = 0

    /** So many bytes nobody has heard yet, and the most there ever were. */
    @Volatile private var waits = 0
    @Volatile private var most = 0

    /** Somebody has pulled it out. */
    @Volatile private var gone = false

    /** An output that takes what it is given and lets go of it when it is told to ([hears]). It may have [less] room than it is asked for, and [keeps] some of that to itself. */
    private fun output(refuses: Boolean = false, less: Int = Int.MAX_VALUE, keeps: Int = 0): SourceDataLine = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SourceDataLine::class.java)) { _, method, args ->
        when (method.name) {
            "open" -> { if (refuses) throw LineUnavailableException("it is in use"); calls += "open"; format = args[0] as AudioFormat; room = minOf(args[1] as Int, less); null }
            "available" -> synchronized(this) { (room - waits - keeps).coerceAtLeast(0) }
            "getBufferSize" -> room
            "write" -> synchronized(this) {
                val (bytes, from, many) = Triple(args[0] as ByteArray, args[1] as Int, args[2] as Int)
                if (gone) return@synchronized 0
                check(waits + many <= room) { "there is no room for that" }
                waits += many; most = maxOf(most, waits)
                given += List(many / 2) { i -> ((bytes[from + 2 * i].toInt() and 0xFF) or (bytes[from + 2 * i + 1].toInt() shl 8)).toShort() }
                many
            }
            else -> { calls += method.name; null }
        }
    } as SourceDataLine
    private fun hears(samples: Int) = synchronized(this) { waits = (waits - 2 * samples).coerceAtLeast(0) }

    /** Always the same, so that it can be seen what has been done to it. */
    private val loud = EndlessSound { it.fill(1_000) }
    private fun threads() = Thread.getAllStackTraces().keys.count { it.name == "garden-sounds" }
    private suspend fun until(what: String, done: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!done()) { check(System.nanoTime() < end) { "waited 10 s for $what" }; delay(2) } }

    /** There is no room for another block, so it is waiting. */
    private suspend fun full() = until("it to be full") { room > 0 && waits > room - 2 * (TuneSound.RATE / 20) }
    private fun listening(air: DeskAir, sound: EndlessSound = loud, does: suspend (stop: suspend () -> Unit) -> Unit) = runBlocking {
        val it = launch(Dispatchers.Default) { air.play(sound) }
        does { withTimeout(10_000) { it.cancelAndJoin() } }
        withTimeout(10_000) { it.join() }
        until("its thread to be gone") { threads() == 0 }
    }

    @Test
    fun `it is given a little at a time, and never more ahead than a fifth of a second`() = listening(DeskAir { output() }) { stop ->
        full()
        assertEquals(listOf(TuneSound.RATE.toFloat(), 16, 1, false), format!!.let { listOf(it.sampleRate, it.sampleSizeInBits, it.channels, it.isBigEndian) })
        assertEquals(listOf("open", "start"), calls)
        val before = given.size
        repeat(10) { val now = given.size; hears(TuneSound.RATE / 20); until("more of it") { given.size > now } }
        assertTrue(given.size > before)
        assertTrue(most <= TuneSound.RATE / 5 * 2, "$most bytes")
        // Out of silence at first, and then all of it.
        assertEquals(0, given[0][0].toInt())
        assertTrue(given[0].zipWithNext().all { (a, b) -> b - a in 0..3 }, "${given[0].take(20)}")
        assertTrue(given.drop(1).all { some -> some.all { it.toInt() == 1_000 } })
        stop()
    }

    @Test
    fun `it steps back in time with what is heard before it and never at once`() {
        val air = DeskAir { output() }
        listening(air) { stop ->
            full()
            val before = given.size
            air.back(0.5f)
            // What it has been given already is heard as it was: that has to be little.
            assertTrue(waits / 2 <= TuneSound.RATE / 10, "${waits / 2 * 1_000 / TuneSound.RATE} ms")
            hears(TuneSound.RATE / 20)
            until("more of it") { given.size > before }
            assertEquals(1_000 to 500, given[before].first().toInt() to given[before].last().toInt())
            assertTrue(given[before].zipWithNext().all { (a, b) -> a - b in 0..1 }, "${given[before].take(20)}")
            air.back(1f)
            hears(TuneSound.RATE / 20)
            until("the next") { given.size > before + 1 }
            assertTrue(given[before + 1].first().toInt() == 500 && given[before + 1].last() > 990, "${given[before + 1].takeLast(5)}")
            stop()
        }
        // Whoever listens anew while something is heard before it hears it like that from the beginning.
        air.back(0.5f)
        val before = given.size
        waits = 0
        listening(air) { stop -> until("some of it") { given.size > before + 1 }; assertTrue(given[before + 1].all { it.toInt() == 500 }, "${given[before + 1].take(5)}"); stop() }
    }

    @Test
    fun `each ear gets its own and it comes and goes for both of them alike`() {
        val wide = object : EndlessSound {
            override val channels = 2
            override fun next(out: ShortArray) { for (i in out.indices) out[i] = if (i % 2 == 0) 1_000 else -400 }
        }
        listening(DeskAir { output() }, wide) { stop ->
            until("some of it") { given.size > 1 }
            assertEquals(2, format!!.channels)
            assertEquals(TuneSound.RATE / 20 * 2, given[0].size, "as long as for one ear")
            assertTrue(given[1].withIndex().all { (i, x) -> x.toInt() == if (i % 2 == 0) 1_000 else -400 })
            val (left, right) = given[0].filterIndexed { i, _ -> i % 2 == 0 } to given[0].filterIndexed { i, _ -> i % 2 == 1 }
            assertEquals(0 to 0, left[0].toInt() to right[0].toInt())
            assertTrue(left.indices.all { abs(left[it] * -0.4 - right[it]) <= 1 }, "${left.take(9)} and ${right.take(9)}")
            stop()
        }
    }

    @Test
    fun `whoever has heard enough hears it go softly, and nothing is left`() = runBlocking {
        // On no other thread's time: once cancel() is back it has been told so.
        val it = launch(Dispatchers.Unconfined) { DeskAir { output() }.play(loud) }
        full()
        val before = given.size
        assertEquals(1, threads())
        it.cancel()
        // It has been waiting for room all the while, and now there is some.
        hears(TuneSound.RATE / 20)
        withTimeout(10_000) { it.join() }
        assertEquals(1, given.size - before, "nothing more of it than its end")
        val last = given.last()
        assertEquals(0, last.last().toInt())
        assertTrue(last.zipWithNext().all { (a, b) -> abs(a - b) <= 3 } && last.first() > 990, "${last.take(5)}")
        assertEquals(listOf("open", "start", "drain", "close"), calls)
        until("its thread to be gone") { threads() == 0 }
    }

    @Test
    fun `it begins softly also where the output never says that there is nothing in it`() = listening(DeskAir { output(keeps = 64) }) { stop ->
        until("some of it") { given.size > 1 }
        assertEquals(0, given[0][0].toInt())
        assertTrue(given[1].all { it.toInt() == 1_000 })
        stop()
    }

    @Test
    fun `run dry it comes back softly`() = listening(DeskAir { output() }) { stop ->
        full()
        val before = given.size
        // The computer had no time for it.
        hears(TuneSound.RATE)
        until("more of it") { given.size > before + 1 }
        assertTrue(given.drop(before).any { some -> some[0].toInt() == 0 && some.zipWithNext().all { (a, b) -> b - a in 0..3 } }, "${given.drop(before).map { it.take(3) }}")
        stop()
    }

    @Test
    fun `on a computer that has no time for it so often it has more ahead from then on`() = listening(DeskAir { output() }) { stop ->
        full()
        assertTrue(room < TuneSound.RATE / 5 * 2, "$room bytes")
        hears(TuneSound.RATE)
        until("another output") { calls.count { it == "open" } == 2 }
        full()
        assertEquals(TuneSound.RATE / 5 * 2, room)
        assertEquals(1, calls.count { it == "close" })
        hears(TuneSound.RATE)
        full()
        assertEquals(2, calls.count { it == "open" }, "once")
        stop()
    }

    @Test
    fun `pulled out it ends by itself, and is put away`() {
        listening(DeskAir { output() }) { full(); gone = true; hears(2_205) }
        assertEquals("close", calls.last())
        assertFalse("drain" in calls)
        // One that takes nothing any more and does not say so.
        calls.clear()
        gone = false
        waits = 0
        listening(DeskAir { output() }) { full() }
        assertEquals("close", calls.last())
    }

    @Test
    fun `an output with less room gets less at a time`() = listening(DeskAir { output(less = 1_024) }) { stop ->
        until("it to be full") { room > 0 && waits == room }
        assertEquals(256, given[0].size)
        hears(256)
        until("more of it") { waits == room }
        stop()
    }

    @Test
    fun `a computer that has no sound, or is using it, is silent and does not mind`() {
        for (none in listOf<() -> SourceDataLine>({ throw IllegalArgumentException("no line") }, { throw LineUnavailableException() }, { output(refuses = true) })) listening(DeskAir(none)) { }
        assertTrue(given.isEmpty())
        // The one these tests run on, whichever that is.
        listening(DeskAir()) { stop -> delay(50); stop() }
    }
}
