package com.silencelen.huginn.ui.buddy

import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenLand
import com.silencelen.huginn.ui.GardenSound
import com.silencelen.huginn.ui.SmallSound
import com.silencelen.huginn.ui.SoundLevels
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.WorldPiece
import com.silencelen.huginn.ui.WorldSound
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is heard in the garden and when: while somebody sees it, and nobody plays a tune, and the buddy may be heard here. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenSoundsTest {
    /** One that plays until it is told to stop, or says that nothing can be heard here. */
    private class Air : EndlessPlayer {
        var on: EndlessSound? = null
        var begun = 0
        var asked = 0
        var mute = false
        override suspend fun play(sound: EndlessSound) {
            asked++
            if (mute) return
            check(on == null) { "two at once" }
            on = sound
            begun++
            try { awaitCancellation() } finally { on = null }
        }
        fun heard(many: Int = 11_025): Int = on?.let { sound -> ShortArray(many).also(sound::next).maxOf { abs(it.toInt()) } } ?: 0
    }
    private class Small : TunePlayer {
        val played = CopyOnWriteArrayList<ShortArray>()
        val stopped = AtomicInteger()
        override fun play(samples: ShortArray): TuneRun {
            played += samples
            return object : TuneRun { override fun heard() = 0; override fun stop() { stopped.incrementAndGet() } }
        }
    }
    private val air = Air()
    private val small = Small()
    private val sounds = GardenSounds(air, small)
    private val may = MutableStateFlow(true)
    private val sea = GardenAround(mapOf(GardenLand.SEA to 1f))
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    /** What listens has a thread of its own, which this clock does not move: it is over only when that has stopped. */
    private fun TestScope.until(so: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (true) { runCurrent(); if (so() || System.currentTimeMillis() > end) return; Thread.sleep(5) }
    }

    @Test
    fun `it is heard while there is something to be heard, and somebody is there`() = runTest {
        sounds.here(sea)
        runCurrent()
        assertEquals(0, air.asked, "nobody has the garden open")
        val open = backgroundScope.launch { sounds.follow(may) }
        runCurrent()
        assertTrue(air.heard() > 200)
        // Further along it goes on, as another land.
        sounds.here(GardenAround(mapOf(GardenLand.WOODS to 1f), night = true))
        runCurrent()
        assertTrue(air.heard() > 100)
        assertEquals(1, air.begun)
        for (none in listOf(null, GardenAround())) {
            sounds.here(none)
            runCurrent()
            assertEquals(null, air.on, "there is nothing in $none")
            pass(60_000)
            sounds.here(sea)
            runCurrent()
            assertTrue(air.on != null)
        }
        assertEquals(3, air.begun)
        open.cancelAndJoin()
        assertEquals(null, air.on)
        pass(60_000)
        assertEquals(3, air.asked)
    }

    @Test
    fun `it gives way to a tune, and whoever has turned the sounds off hears none of it`() = runTest {
        sounds.here(sea)
        may.value = false
        backgroundScope.launch { sounds.follow(may) }
        pass(60_000)
        assertEquals(0, air.asked)
        may.value = true
        runCurrent()
        assertEquals(1, air.begun)
        may.value = false
        runCurrent()
        assertEquals(null, air.on)
        may.value = true
        until { air.begun == 2 }
        assertEquals(2, air.begun)
    }

    @Test
    fun `where nothing can be heard just now it is tried again, and not all the time`() = runTest {
        air.mute = true
        sounds.here(sea)
        val open = backgroundScope.launch { sounds.follow(may) }
        pass(30_000)
        assertTrue(air.asked in 5..15, "${air.asked} times in half a minute")
        air.mute = false
        pass(5_000)
        assertEquals(1, air.begun)
        assertTrue(air.on != null)
        open.cancelAndJoin()
        val asked = air.asked
        pass(30_000)
        assertEquals(asked, air.asked)
    }

    private fun until(what: String, done: () -> Boolean) = runBlocking {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) { check(System.nanoTime() < end) { "waited 10 s for $what" }; delay(3) }
    }

    @Test
    fun `a stone and its steps are heard as they are seen, and each of them is put away`() {
        val clock = MutableStateFlow(true)
        runBlocking {
            // Before anybody listens nothing is kept for later.
            sounds.hop(0)
            val open = launch(Dispatchers.Default) { sounds.follow(clock) }
            until("it to listen") { sounds.sinks(); small.played.isNotEmpty() }
            assertContentEquals(GardenSound.sinks(), small.played[0])
            until("quiet") { small.stopped.get() == small.played.size }
            small.played.clear()
            small.stopped.set(0)
            sounds.hop(0)
            until("the first") { small.played.size == 1 }
            sounds.hop(3)
            until("the next") { small.played.size == 2 }
            sounds.sinks()
            until("the last") { small.played.size == 3 }
            assertContentEquals(GardenSound.hop(0), small.played[0])
            assertContentEquals(GardenSound.hop(3), small.played[1])
            assertContentEquals(GardenSound.sinks(), small.played[2])
            // No more than three are heard at once, and the stone goes first.
            until("quiet after it") { small.stopped.get() == 3 }
            repeat(6) { n -> sounds.step(); until("a step") { small.played.size == 4 + n } }
            assertTrue(small.played.drop(3).zipWithNext().none { (a, b) -> a.contentEquals(b) }, "no step is like the last")
            until("all of them to be put away") { small.stopped.get() == 9 }
            // Whatever number somebody counts to.
            sounds.hop(-1)
            sounds.hop(99)
            until("those") { small.played.size == 11 }
            open.cancelAndJoin()
            assertEquals(11, small.stopped.get(), "what has begun has rung out by then")
            sounds.hop(1)
            delay(50)
            assertEquals(11, small.played.size)
        }
    }

    @Test
    fun `it calls also where nobody has the garden open or has looked at the app for long, and is no quieter for that`() = runBlocking {
        class Heard : TunePlayer {
            val loud = CopyOnWriteArrayList<Pair<SmallSound, Float>>()
            override fun play(samples: ShortArray): TuneRun? = null
            override fun play(sound: SmallSound, loud: Float): TuneRun? { this.loud += sound to loud; return null }
        }
        for (night in listOf(false, true)) {
            val heard = Heard()
            GardenSounds(air, heard, night = { night }).calls()
            withTimeout(5_000) { while (heard.loud.isEmpty()) delay(10) }
            val (sound, loud) = heard.loud.single()
            assertEquals(if (night) SoundLevels.NIGHT else 1f, loud)
            assertContentEquals(WorldSound.of(WorldPiece.CALL).samples, sound.samples)
        }
        val none = Heard()
        GardenSounds(air, none, pieces = SoundLevels.HEARD - WorldPiece.CALL).calls()
        delay(200)
        assertEquals(0, none.loud.size)
    }
}
