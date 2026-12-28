package com.silencelen.huginn.ui.buddy

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.SoundLevels
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.VoiceSound
import com.silencelen.huginn.ui.WorldPiece
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** It purrs when somebody pets it, and the next time it hums. In real time: what plays it has threads of its own. */
@OptIn(ExperimentalCoroutinesApi::class)
class BuddyVoiceTest {
    private class Player : TunePlayer {
        val played = mutableListOf<Int>()
        val heard = mutableListOf<ShortArray>()
        @Volatile var stopped = 0
        @Volatile var mute = false
        override fun play(samples: ShortArray): TuneRun? {
            if (mute) return null
            synchronized(played) { played += samples.size; heard += samples }
            return object : TuneRun {
                override fun heard(): Int = 0
                override fun stop() { stopped++ }
            }
        }
    }

    private val window = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(window + SupervisorJob())
    private val player = Player()
    @Volatile private var may = true
    private val voice = BuddyVoice(player) { may }
    private val sheet = BuddySheet(key = "a", size = 1, frames = listOf(listOf(".")), clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0))))

    /** Two short notes: humming them takes about half a second. */
    private val tune = listOf(listOf(JsonPrimitive("C4"), JsonPrimitive(1)), listOf(JsonPrimitive("E4"), JsonPrimitive(1)))
    private fun buddy(pose: String = "idle", hums: List<List<JsonPrimitive>>? = tune) = BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Pilo", mood = BuddyMood(pose = pose), hums = hums)), sheet = sheet)
    private val state = MutableStateFlow(buddy())
    private var touches = 0L
    private fun act(clip: String = BuddyClips.PETTED) { state.value = state.value.copy(act = BuddyAct(++touches, clip, sheet)) }

    private fun <T> there(what: () -> T): T = runBlocking(window) { what() }
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000
        while (!there(done)) { check(System.nanoTime() < end) { "waited 15 s for $what" }; Thread.sleep(3) }
    }
    private fun quiet() = until("the end of it") { voice.sound == null }
    private fun kind() = voice.sound?.let { if (it.hums.isEmpty()) "purrs" else "hums" }

    @AfterTest
    fun close() = scope.cancel()

    @Test
    fun `one time it purrs, and the next time it hums`() {
        val life = scope.launch { voice.follow(state) }
        there { act() }
        until("the first") { voice.sound != null }
        assertEquals("purrs", there(::kind))
        assertEquals(listOf(VoiceSound.purr().size), player.played)
        // Whoever goes on petting it hears it purr anew.
        there { act() }
        until("the next one") { player.played.size == 2 }
        assertEquals("purrs", there(::kind))
        there { state.value = state.value.copy(act = null) }
        quiet()
        Thread.sleep(80)
        assertNull(there(::kind))
        assertEquals(2, player.stopped)
        there { act() }
        // That is over in half a second.
        var second: BuddyVoice.Sound? = null
        until("the second") { second = voice.sound; second != null }
        assertEquals(2, second!!.hums.size, "it hums")
        // They are at it still when that is over: it purrs again.
        there { act() }
        until("the third") { kind() == "purrs" }
        assertEquals(4, player.played.size)
        life.cancel()
        until("it to be quiet when nobody sees it any more") { voice.sound == null }
        assertEquals(4, player.stopped)
    }

    @Test
    fun `each touch is answered at once and what it was at goes softly within that time`() {
        val ends = mutableListOf<Pair<Int, Long>>()
        val begins = mutableListOf<Long>()
        val player = object : TunePlayer {
            override fun play(samples: ShortArray): TuneRun = synchronized(ends) {
                val n = begins.size
                begins += System.nanoTime()
                heard += samples
                object : TuneRun {
                    override fun heard(): Int = 0
                    override fun stop() = error("cut off")
                    override fun fades(ms: Int) { assertTrue(ms in 1..80); synchronized(ends) { ends += n to System.nanoTime() } }
                }
            }
            val heard = mutableListOf<ShortArray>()
        }
        val voice = BuddyVoice(player) { true }
        val life = scope.launch { voice.follow(state) }
        repeat(5) { n -> there { act() }; until("purr $n") { synchronized(ends) { begins.size == n + 1 } } }
        assertEquals("purrs", there { voice.sound!!.let { if (it.hums.isEmpty()) "purrs" else "hums" } }, "and does not hum in between")
        assertEquals(listOf(0, 1, 2, 3), synchronized(ends) { ends.map { it.first } })
        for ((n, at) in ends) assertTrue(at <= begins[n + 1], "the last one is on its way out before the next one begins")
        assertTrue(player.heard.zipWithNext().none { (a, b) -> a.contentEquals(b) }, "each time in another way")
        life.cancel()
        until("the end") { synchronized(ends) { ends.size == 5 } }
    }

    @Test
    fun `it never purrs twice in the same way`() {
        there { state.value = buddy(hums = null) }
        repeat(VoiceSound.PURRS + 1) { n ->
            val life = scope.launch { voice.follow(state) }
            there { act() }
            until("purr $n") { player.heard.size == n + 1 }
            life.cancel()
            quiet()
        }
        val heard = there { player.heard.toList() }
        for ((one, next) in heard.zipWithNext()) assertTrue(!one.contentEquals(next), "the same one twice")
        assertTrue(heard.first().contentEquals(heard.last()), "and then from the beginning")
    }

    @Test
    fun `one whose hum somebody has left out purrs each time and without its purr it is only seen`() {
        val purrs = BuddyVoice(player, SoundLevels.HEARD - WorldPiece.HUM) { true }
        val life = scope.launch { purrs.follow(state) }
        repeat(2) { n ->
            there { act() }
            until("purr $n") { purrs.sound != null }
            assertEquals(0, there { purrs.sound!!.hums.size })
            assertEquals(n + 1, player.played.size)
            there { state.value = state.value.copy(act = null) }
            until("the end of it") { purrs.sound == null }
        }
        life.cancel()
        val hums = BuddyVoice(player, SoundLevels.HEARD - WorldPiece.PET) { true }
        scope.launch { hums.follow(state) }
        there { act() }
        until("it to be seen") { hums.sound != null }
        assertEquals(2, player.played.size, "and nothing is heard")
        until("the end of that") { hums.sound == null }
        there { act() }
        until("it to hum") { hums.sound?.hums?.size == 2 }
        assertEquals(3, player.played.size)
    }

    @Test
    fun `without a tune it only purrs, and so it does asleep, and a sign says nothing`() {
        state.value = buddy(hums = null)
        scope.launch { voice.follow(state) }
        for (now in listOf(buddy(hums = null), buddy(hums = null), buddy(pose = "asleep"), buddy(pose = "asleep"))) {
            there { state.value = now; act() }
            until("it to purr") { kind() == "purrs" }
            there { state.value = state.value.copy(act = null) }
            quiet()
        }
        there { state.value = buddy(pose = "away"); act() }
        there { state.value = buddy(); act(BuddyClips.POKED) }
        Thread.sleep(150)
        assertNull(there(::kind))
        there { act() }
        until("it to hum") { kind() == "hums" }
        assertEquals(5, player.played.size)
    }

    @Test
    fun `where it is not to be heard, or cannot be, it is seen all the same`() {
        may = false
        scope.launch { voice.follow(state) }
        there { act() }
        until("it to purr") { kind() == "purrs" }
        assertTrue(player.played.isEmpty())
        assertNotNull(there { voice.sound }).let { assertTrue(it.long in 2_900..3_300) }
        quiet()
        may = true
        player.mute = true
        there { act() }
        until("it to hum") { kind() == "hums" }
        quiet()
        assertEquals(0, player.stopped)
    }

    /** Ten notes, which take about two seconds. */
    private val slow = List(10) { listOf(JsonPrimitive("C4"), JsonPrimitive(1)) }
    private fun humming() {
        scope.launch { voice.follow(state) }
        there { act() }
        until("it to purr") { kind() == "purrs" }
        there { state.value = state.value.copy(act = null) }
        quiet()
        there { act() }
        until("it to hum") { kind() == "hums" && player.played.size == 2 }
        there { state.value = state.value.copy(act = null) }
    }

    @Test
    fun `once it may not be heard any more it is only seen`() {
        state.value = buddy(hums = slow)
        humming()
        assertEquals(1, player.stopped)
        may = false
        until("nothing to be heard") { player.stopped == 2 }
        assertEquals("hums", there(::kind))
        quiet()
        assertEquals(2, player.stopped, "once")
    }

    @Test
    fun `of the last server's nothing more is heard, and the next one purrs first`() {
        state.value = buddy(hums = slow)
        humming()
        val at = System.nanoTime()
        there { state.value = BuddyState() }
        quiet()
        assertTrue(System.nanoTime() - at < 1_000_000_000, "at once")
        assertEquals(2, player.stopped)
        there { state.value = buddy().let { it.copy(view = it.view!!.copy(family = "g")) }; act() }
        until("it to purr") { kind() == "purrs" }
    }

    @Test
    fun `for whoever has just come it purrs first`() {
        val first = scope.launch { voice.follow(state) }
        there { act() }
        until("it to purr") { kind() == "purrs" }
        first.cancel()
        quiet()
        scope.launch { voice.follow(state) }
        there { act() }
        until("it to purr again") { kind() == "purrs" }
    }

    @Test
    fun `whoever comes back is not answered for a touch of before`() {
        val first = scope.launch { voice.follow(state) }
        there { act() }
        until("it to purr") { kind() == "purrs" }
        first.cancel()
        quiet()
        // That touch is there still.
        scope.launch { voice.follow(state) }
        Thread.sleep(150)
        assertNull(there(::kind))
        assertEquals(1, player.played.size)
    }
}
