package com.silencelen.huginn.ui.buddy

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyEgg
import com.silencelen.huginn.data.BuddyGift
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenLand
import com.silencelen.huginn.ui.Heard
import com.silencelen.huginn.ui.SmallSound
import com.silencelen.huginn.ui.SoundLevels
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.WorldPiece
import com.silencelen.huginn.ui.WorldSound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is heard of the buddy's world: who goes first, how loud each is where they are, and what somebody does to it anywhere. In real time: what plays it has threads of its own. */
class GardenOrderTest {
    private class Air : EndlessPlayer {
        val back = CopyOnWriteArrayList<Pair<Long, Float>>()
        @Volatile var on: EndlessSound? = null
        override fun back(less: Float) { back += System.nanoTime() / 1_000_000 to less }
        override suspend fun play(sound: EndlessSound) { on = sound; try { awaitCancellation() } finally { on = null } }
    }

    /** One that has been played, and how that ended: null as long as it goes on, 0 where it was only put away. */
    private class Played(val sound: SmallSound, val loud: Float, val at: Long) { @Volatile var faded: Int? = null; @Volatile var over = 0 }
    private class Small : TunePlayer {
        val all = CopyOnWriteArrayList<Played>()
        val ready = CopyOnWriteArrayList<Boolean>()
        override fun play(samples: ShortArray): TuneRun? = error("nobody asks for that")
        override fun ready(soon: Boolean) { ready += soon }
        override fun play(sound: SmallSound, loud: Float): TuneRun {
            val one = Played(sound, loud, System.nanoTime() / 1_000_000)
            all += one
            return object : TuneRun {
                override fun heard(): Int? = 0.takeIf { one.over == 0 }
                override fun stop() { one.faded = one.faded ?: 0; one.over++ }
                override fun fades(ms: Int) { one.faded = ms; one.over++ }
            }
        }
        fun of(piece: WorldPiece): List<Played> = all.filter { one -> MADE.getValue(piece).any { it.contentEquals(one.sound.samples) } }
    }
    private companion object {
        val MADE: Map<WorldPiece, List<ShortArray>> = (WorldPiece.entries - WorldPiece.HUM).associateWith { piece -> List(piece.versions) { WorldSound.of(piece, it).samples } }
    }

    private val air = Air()
    private val small = Small()
    private val all = WorldPiece.entries.toSet()
    private val sounds = GardenSounds(air, small, pieces = all, most = emptyMap())
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val may = MutableStateFlow(true)
    private val hills = GardenAround(mapOf(GardenLand.HOME to 1f))
    private val sheet = BuddySheet(key = "a", size = 1, frames = listOf(listOf(".")), clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0))))
    private fun buddy(pose: String = "idle") = BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Pilo", mood = BuddyMood(pose = pose))), sheet = sheet)
    private val state = MutableStateFlow(buddy())
    private var touches = 0L

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000
        while (!done()) { check(System.nanoTime() < end) { "waited 15 s for $what: ${small.all.size} played" }; Thread.sleep(2) }
    }

    /** They are in the garden, and all there is to be heard has been made. */
    private fun garden(around: GardenAround = hills) {
        sounds.here(around)
        scope.launch { sounds.follow(may) }
        until("somebody to listen") { sounds.play(WorldPiece.SINKS); small.all.isNotEmpty() }
        until("all of them to have been made") { sounds.play(WorldPiece.TREASURE); small.of(WorldPiece.TREASURE).isNotEmpty() }
        // Of those that came meanwhile one waits for its turn.
        Thread.sleep(50)
        sounds.ends(WorldPiece.TREASURE)
        until("quiet") { small.all.all { it.over > 0 } }
        small.all.clear()
    }
    private fun act(clip: String) { state.value = state.value.copy(act = BuddyAct(++touches, clip, sheet)) }

    @AfterTest
    fun close() = scope.cancel()

    @Test
    fun `three at once are enough and for a fourth the oldest goes softly`() {
        garden()
        for ((n, piece) in listOf(WorldPiece.FOUND, WorldPiece.CAUGHT, WorldPiece.DOOR_OPEN).withIndex()) { sounds.play(piece); until("$piece") { small.all.size == n + 1 } }
        assertTrue(small.all.all { it.faded == null })
        sounds.play(WorldPiece.TAP)
        until("the fourth") { small.all.size == 4 }
        until("the first to go") { small.all[0].faded != null }
        assertEquals(listOf(80, null, null, null), small.all.map { it.faded })
        until("all of them to be over") { small.all.all { it.over > 0 } }
        Thread.sleep(50)
        assertEquals(listOf(1, 1, 1, 1), small.all.map { it.over }, "each is put away once")
    }

    @Test
    fun `the same one is not heard twice in a moment and never twice in the same way`() {
        garden()
        repeat(5) { sounds.play(WorldPiece.TAP) }
        until("one") { small.all.isNotEmpty() }
        Thread.sleep(60)
        assertEquals(1, small.all.size)
        repeat(9) { n -> Thread.sleep(90); sounds.play(WorldPiece.TAP); until("another") { small.all.size == n + 2 } }
        assertTrue(small.all.zipWithNext().none { (a, b) -> a.sound.samples.contentEquals(b.sound.samples) })
        // Two that are counted are two.
        small.all.clear()
        sounds.hop(1)
        sounds.hop(2)
        until("both") { small.all.size == 2 }
    }

    @Test
    fun `nothing begins by itself while something big is heard`() {
        garden()
        sounds.play(WorldPiece.NEW_WORK)
        until("the big one") { small.all.size == 1 }
        sounds.step()
        sounds.play(WorldPiece.LANTERN, 2)
        Thread.sleep(80)
        assertEquals(1, small.all.size)
        sounds.play(WorldPiece.TAP)
        until("the touch") { small.all.size == 2 }
        assertNull(small.all[0].faded)
    }

    @Test
    fun `what goes on behind them steps back at once and comes back slowly`() {
        garden()
        until("all of it") { air.back.last().second == 1f }
        air.back.clear()
        val at = System.nanoTime() / 1_000_000
        sounds.play(WorldPiece.FOUND)
        until("it to be back") { air.back.lastOrNull()?.second == SoundLevels.BACK }
        val down = air.back.toList()
        assertTrue(down.zipWithNext().all { (a, b) -> b.second < a.second } && down.size >= 4, "in steps: $down")
        assertTrue(down.last().first - at < 1_000, "$down")
        until("all of it again") { air.back.last().second == 1f }
        val up = air.back.drop(down.size)
        assertTrue(up.zipWithNext().all { (a, b) -> b.second > a.second } && up.last().first - up.first().first >= 700, "$up")
        // A foot in the snow is no reason for that.
        air.back.clear()
        sounds.step()
        until("the step") { small.of(WorldPiece.STEP).isNotEmpty() }
        Thread.sleep(60)
        assertTrue(air.back.isEmpty(), "${air.back}")
    }

    @Test
    fun `for what is over in a moment nothing steps back`() {
        garden()
        until("all of it") { air.back.last().second == 1f }
        air.back.clear()
        for (piece in listOf(WorldPiece.BOUNCE, WorldPiece.CLICK, WorldPiece.TAP)) { sounds.play(piece, 0); until("$piece") { small.of(piece).isNotEmpty() }; Thread.sleep(90) }
        assertTrue(air.back.isEmpty(), "${air.back}")
    }

    @Test
    fun `whoever is not heard any more leaves room for the next one`() {
        garden()
        for (n in 0..2) sounds.play(WorldPiece.BOUNCE, n)
        until("three") { small.all.size == 3 }
        // Each of them is a knock, and what rings on after that nobody hears.
        Thread.sleep(350)
        sounds.step()
        until("a step") { small.of(WorldPiece.STEP).isNotEmpty() || small.all.all { it.over > 0 } }
        assertEquals(1, small.of(WorldPiece.STEP).size)
        assertTrue(small.all.none { it.faded == 80 }, "none of them had to go for it")
    }

    @Test
    fun `two music boxes are never heard at once and of those that wait only the last is`() {
        garden()
        sounds.play(WorldPiece.NEW_WORK)
        until("the first") { small.all.size == 1 }
        sounds.play(WorldPiece.PARTY)
        Thread.sleep(150)
        sounds.play(WorldPiece.TREASURE)
        Thread.sleep(500)
        assertEquals(1, small.all.size)
        until("the next") { small.all.size == 2 }
        assertEquals(1, small.of(WorldPiece.TREASURE).size)
        val apart = small.all[1].at - small.all[0].at
        assertTrue(apart in 1_200..3_100, "$apart ms after the first")
        assertTrue(small.all.none { it.faded == 80 }, "nobody has to go for it")
        until("quiet") { small.all.all { it.over > 0 } }
        assertEquals(2, small.all.size)
        // Whoever has waited for three seconds is not heard any more: that has been long ago.
        small.all.clear()
        sounds.play(WorldPiece.PARTY)
        until("their party") { small.all.size == 1 }
        sounds.play(WorldPiece.NEW_WORK)
        until("the end of it") { small.all.all { it.over > 0 } }
        Thread.sleep(300)
        assertEquals(1, small.all.size)
    }

    @Test
    fun `what was turned off while it was made does not begin after that`() {
        val slow = GardenSounds(air, small) { piece, n -> if (piece == WorldPiece.HATCH) Thread.sleep(500); MADE.getValue(piece)[n].let { SmallSound(it, 2) } }
        along(slow)
        act(BuddyClips.HATCHING)
        Thread.sleep(150)
        may.value = false
        Thread.sleep(700)
        assertEquals(0, small.all.size)
    }

    @Test
    fun `nobody at the window waits for a player that puts its things away`() {
        val told = CopyOnWriteArrayList<Boolean>()
        val slow = object : TunePlayer {
            override fun play(samples: ShortArray): TuneRun? = null
            override fun ready(soon: Boolean) { if (!soon) Thread.sleep(800); told += soon }
        }
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { window ->
            val some = GardenSounds(air, slow)
            val on = CoroutineScope(window).launch { some.follow(may) }
            until("it to be ready") { told.toList() == listOf(true) }
            on.cancel()
            Thread.sleep(50)
            val at = System.nanoTime()
            runBlocking(window) { }
            assertTrue((System.nanoTime() - at) / 1_000_000 < 400, "${(System.nanoTime() - at) / 1_000_000} ms")
            until("it to be told so") { told.toList() == listOf(true, false) }
        }
    }

    @Test
    fun `by night all of that is a little quieter`() {
        garden(hills.copy(night = true))
        sounds.play(WorldPiece.TAP)
        until("it") { small.all.size == 1 }
        assertEquals(SoundLevels.NIGHT, small.all[0].loud)
        sounds.here(hills)
        Thread.sleep(100)
        sounds.play(Heard(WorldPiece.RUSTLE, loud = 0.5f))
        until("that") { small.all.size == 2 }
        assertEquals(0.5f, small.all[1].loud)
    }

    @Test
    fun `the very small ones are only seen and of a ball it is heard where it lands and that it is caught`() {
        val asked = CopyOnWriteArrayList<Pair<WorldPiece, Int>>()
        val some = GardenSounds(air, small) { piece, n -> asked += piece to n; MADE.getValue(piece)[n].let { SmallSound(it, 2) } }
        some.here(hills)
        scope.launch { some.follow(may) }
        until("it is there") { asked.any { it.first == WorldPiece.TREASURE } }
        val silent = listOf(WorldPiece.LIFT, WorldPiece.FALLS, WorldPiece.CLOTH, WorldPiece.THROWN, WorldPiece.RUSTLE, WorldPiece.DOOR_SHUT)
        for (piece in silent) { some.play(piece); some.anywhere(Heard(piece)) }
        for (n in 0..2) some.play(WorldPiece.BOUNCE, n)
        some.play(WorldPiece.CAUGHT)
        // Each of them goes its own way: which one is there first is not said.
        until("both") { small.of(WorldPiece.BOUNCE).isNotEmpty() && small.of(WorldPiece.CAUGHT).isNotEmpty() }
        assertEquals(2, small.all.size)
        assertEquals(1, small.of(WorldPiece.BOUNCE).size)
        assertEquals(emptyList(), asked.filter { (piece, n) -> piece in silent || piece == WorldPiece.BOUNCE && n > 0 })
    }

    @Test
    fun `what somebody has left out is never made and takes nobody's place and nothing steps back for it`() {
        val asked = CopyOnWriteArrayList<WorldPiece>()
        val some = GardenSounds(air, small, pieces = all - WorldPiece.NEW_WORK - WorldPiece.FOUND - WorldPiece.TAP) { piece, n -> asked += piece; WorldSound.of(piece, n) }
        some.here(hills)
        scope.launch { some.follow(may) }
        scope.launch { some.along(state, may) }
        // The rest is there, but for what the buddy's voice makes itself.
        val rest = all - WorldPiece.NEW_WORK - WorldPiece.FOUND - WorldPiece.TAP - WorldPiece.PET - WorldPiece.PURR - WorldPiece.HUM
        until("all the others") { asked.toSet() == rest }
        air.back.clear()
        for (piece in listOf(WorldPiece.NEW_WORK, WorldPiece.FOUND, WorldPiece.TAP)) { some.play(piece); some.anywhere(Heard(piece)) }
        act(BuddyClips.POKED)
        Thread.sleep(150)
        assertEquals(0, small.all.size)
        // While a new work is heard no step is, and none of these is.
        some.step()
        until("a step") { small.all.size == 1 }
        assertTrue(air.back.isEmpty(), "${air.back}")
        assertEquals(rest, asked.toSet())
    }

    @Test
    fun `whoever is in a room hears it and what is outside of it`() {
        sounds.here(GardenAround())
        scope.launch { sounds.follow(may) }
        Thread.sleep(50)
        assertNull(air.on, "there is nothing to be heard, and it is not known what is outside")
        sounds.within(hills)
        until("something") { air.on != null }
        val some = ShortArray(44_100)
        repeat(3) { air.on!!.next(some) }
        assertEquals(2, air.on!!.channels)
        assertTrue(some.maxOf { abs(it.toInt()) } in 20..4_000, "${some.maxOf { abs(it.toInt()) }}")
        sounds.within(null)
        until("nothing") { air.on == null }
    }

    @Test
    fun `for as long as somebody is in the garden it is ready for the next one`() {
        garden()
        assertEquals(listOf(true), small.ready.toList())
        may.value = false
        until("it to be told so") { small.ready.toList() == listOf(true, false) }
        sounds.play(WorldPiece.TAP)
        Thread.sleep(80)
        assertTrue(small.all.isEmpty(), "with the sounds turned off nothing is heard")
    }

    @Test
    fun `what is heard goes softly where nobody listens any more`() {
        garden()
        sounds.play(WorldPiece.TREASURE)
        until("something long") { small.all.size == 1 }
        assertNull(small.all[0].faded)
        may.value = false
        until("it to go") { small.all[0].over > 0 }
        Thread.sleep(50)
        assertEquals(80 to 1, small.all[0].faded to small.all[0].over, "softly, and once")
        // Its place is free again.
        may.value = true
        until("somebody to listen again") { sounds.play(WorldPiece.TAP); small.all.size > 1 }
    }

    // ------------------------------------------------------------ wherever the buddy is seen

    /** Whoever goes along with it waits for whatever is done to it next, and for an egg. */
    private fun along(some: GardenSounds = sounds) { scope.launch { some.along(state, may) }; until("somebody to listen") { state.subscriptionCount.value == 2 } }

    @Test
    fun `an egg that hatches is heard all over the app and a poke is heard softer than in the garden`() {
        act(BuddyClips.POKED)
        along()
        Thread.sleep(50)
        assertTrue(small.all.isEmpty(), "that has been before")
        act(BuddyClips.HATCHING)
        until("it to hatch") { small.of(WorldPiece.HATCH).size == 1 }
        assertEquals(SoundLevels.ELSEWHERE, small.all[0].loud)
        act(BuddyClips.POKED)
        until("the poke") { small.of(WorldPiece.TAP).size == 1 }
        assertEquals(SoundLevels.ELSEWHERE, small.all[1].loud)
        sounds.here(hills)
        act(BuddyClips.POKED)
        Thread.sleep(100)
        act(BuddyClips.POKED)
        until("the next one") { small.of(WorldPiece.TAP).size >= 2 }
        assertEquals(1f, small.of(WorldPiece.TAP).last().loud)
        may.value = false
        Thread.sleep(50)
        val many = small.all.size
        act(BuddyClips.HATCHING)
        Thread.sleep(100)
        assertEquals(many, small.all.size)
    }

    @Test
    fun `outside the garden it is as by night where it is night`() {
        val late = GardenSounds(air, small, night = { true }, pieces = all)
        along(late)
        act(BuddyClips.HATCHING)
        until("it to hatch") { small.all.size == 1 }
        assertEquals(SoundLevels.NIGHT * SoundLevels.ELSEWHERE, small.all[0].loud)
        assertNotNull(late.touches.play(WorldSound.of(WorldPiece.PET)))
        assertEquals(SoundLevels.NIGHT * SoundLevels.ELSEWHERE, small.all[1].loud)
        // The garden says itself how late it is there.
        late.here(hills)
        act(BuddyClips.POKED)
        until("the poke") { small.all.size == 3 }
        assertEquals(1f, small.all[2].loud)
    }

    @Test
    fun `where nothing moves an egg only opens and is heard to do so at once`() {
        val asked = CopyOnWriteArrayList<WorldPiece>()
        val some = GardenSounds(air, small, pieces = all) { piece, n -> asked += piece; WorldSound.of(piece, n) }
        state.value = buddy().copy(view = BuddyView(buddy = null, egg = BuddyEgg(1, 0)))
        scope.launch { some.along(state, may) { false } }
        until("it to be made") { WorldPiece.HATCHED in asked }
        act(BuddyClips.HATCHING)
        until("it to open") { small.of(WorldPiece.HATCHED).size == 1 }
        Thread.sleep(100)
        assertEquals(1, small.all.size)
        assertTrue(WorldPiece.HATCH !in asked)
    }

    @Test
    fun `what it is given is heard once it has taken it and its sign only taps`() {
        along()
        state.value = state.value.copy(gift = BuddyGift(1, clothes = false))
        until("two bites") { small.of(WorldPiece.TREAT).size == 1 }
        state.value = state.value.copy(gift = BuddyGift(2, clothes = true))
        until("a cloth") { small.of(WorldPiece.CLOTH).size == 1 }
        // To its purr the voice answers, but there is only a sign.
        act(BuddyClips.PETTED)
        Thread.sleep(100)
        assertEquals(2, small.all.size)
        state.value = buddy(pose = "away").copy(gift = state.value.gift)
        act(BuddyClips.PETTED)
        until("a tap") { small.of(WorldPiece.TAP).size == 1 }
        assertEquals(3, small.all.size)
    }

    @Test
    fun `where there is only an egg what is heard but once is made before it is wanted`() {
        fun made(state: BuddyState): List<WorldPiece> {
            val asked = CopyOnWriteArrayList<WorldPiece>()
            val some = GardenSounds(Air(), Small()) { piece, _ -> asked += piece; SmallSound(ShortArray(10)) }
            scope.launch { some.along(MutableStateFlow(state), may) }
            Thread.sleep(400)
            return asked.distinct()
        }
        val egg = buddy().copy(view = BuddyView(buddy = null))
        assertEquals(setOf(WorldPiece.FLAP, WorldPiece.EGG_DOWN, WorldPiece.LANDS, WorldPiece.CROAK, WorldPiece.TAP, WorldPiece.HATCH), made(egg).toSet())
        assertEquals(emptyList(), made(buddy()), "whoever has one has something else to wait for as the app opens")
        assertEquals(emptyList(), made(BuddyState()), "nor is it known yet whether there is one")
    }

    @Test
    fun `an egg that comes later is made before it hatches as well`() {
        val asked = CopyOnWriteArrayList<WorldPiece>()
        val some = GardenSounds(air, small) { piece, _ -> asked += piece; SmallSound(ShortArray(10)) }
        scope.launch { some.along(state, may) }
        Thread.sleep(200)
        assertEquals(emptyList(), asked)
        state.value = buddy().let { it.copy(view = it.view!!.copy(egg = BuddyEgg(1, 0))) }
        until("that") { WorldPiece.HATCH in asked }
    }

    @Test
    fun `whoever ends it does not wait for what is being made`() = runBlocking {
        val making = AtomicInteger()
        val slow = GardenSounds(air, small) { piece, n -> making.incrementAndGet(); Thread.sleep(800); MADE.getValue(piece)[n].let { SmallSound(it, 2) } }
        val on = scope.launch { slow.follow(may) }
        until("the first of them") { making.get() == 1 }
        val at = System.nanoTime()
        on.cancelAndJoin()
        assertTrue((System.nanoTime() - at) / 1_000_000 < 400, "${(System.nanoTime() - at) / 1_000_000} ms")
        Thread.sleep(1_200)
        assertEquals(1, making.get(), "and none is begun after that")
    }

    @Test
    fun `a touch that cannot be answered in time is not answered late but something big is`() {
        val slow = GardenSounds(air, small, pieces = all) { piece, n -> if (piece == WorldPiece.LIFT || piece == WorldPiece.HATCH) Thread.sleep(500); MADE.getValue(piece)[n].let { SmallSound(it, 2) } }
        along(slow)
        slow.anywhere(Heard(WorldPiece.LIFT, 0))
        slow.anywhere(Heard(WorldPiece.HATCH))
        until("the egg") { small.of(WorldPiece.HATCH).size == 1 }
        Thread.sleep(300)
        assertEquals(1, small.all.size)
        // Now there is one.
        slow.anywhere(Heard(WorldPiece.LIFT, 0))
        until("the next touch") { small.of(WorldPiece.LIFT).size == 1 }
    }

    @Test
    fun `the raven is heard where it brings the egg and from the left the other way round`() {
        along()
        sounds.brings(0, 200, fromLeft = false)
        until("a beat") { small.all.size == 1 }
        assertTrue(small.all[0].sound.samples.contentEquals(MADE.getValue(WorldPiece.FLAP)[0]))
        assertEquals(SoundLevels.ELSEWHERE, small.all[0].loud)
        sounds.brings(700, 800, fromLeft = true)
        until("another") { small.all.size == 2 }
        val (heard, made) = small.all[1].sound.samples to MADE.getValue(WorldPiece.FLAP)[1]
        assertTrue(heard.indices.all { heard[it] == made[it xor 1] })
    }

    @Test
    fun `a second pet within the time of the first goes on purring`() {
        val voice = BuddyVoice(sounds.touches) { true }
        along()
        scope.launch { voice.follow(state) }
        Thread.sleep(50)
        // After these each of its purrs has been made, and none takes any time.
        repeat(3) { n -> act(BuddyClips.PETTED); until("purr $n") { small.all.size == n + 1 }; Thread.sleep(150) }
        assertEquals(listOf(80, 80, null), small.all.map { it.faded }, "each time it purrs anew")
        until("quiet") { voice.sound == null && small.all.all { it.over > 0 } }
        small.all.clear()
        act(BuddyClips.PETTED)
        until("it to purr") { small.all.size == 1 }
        act(BuddyClips.PETTED)
        Thread.sleep(300)
        assertEquals(listOf<Int?>(null), small.all.map { it.faded }, "one purr, and it goes on")
        assertNotNull(voice.sound)
        act(BuddyClips.PETTED)
        until("the next one") { small.all.size == 2 }
        until("the first to go") { small.all[0].faded == 80 }
        assertNull(small.all[1].faded)
        until("quiet again") { voice.sound == null && small.all.all { it.over > 0 } }
    }

    @Test
    fun `a player that fails leaves no place behind`() {
        val broken = GardenSounds(air, object : TunePlayer {
            override fun play(samples: ShortArray): TuneRun? = error("nobody asks for that")
            override fun play(sound: SmallSound, loud: Float): TuneRun? = error("this phone does not like that")
        })
        sounds.here(hills)
        scope.launch { broken.follow(may) }
        until("somebody to listen") { air.back.isNotEmpty() }
        assertNull(broken.touches.play(WorldSound.of(WorldPiece.PET)))
        Thread.sleep(300)
        assertEquals(1f, air.back.last().second)
    }

    @Test
    fun `whoever pets it is answered in the same order as all the rest`() {
        along()
        val purr = WorldSound.of(WorldPiece.PET)
        val run = assertNotNull(sounds.touches.play(purr))
        assertEquals(SoundLevels.ELSEWHERE, small.all[0].loud)
        assertNull(sounds.touches.play(purr), "at once")
        run.fades(80)
        run.stop()
        assertEquals(1 to 80, small.all[0].over to small.all[0].faded)
        sounds.here(hills)
        Thread.sleep(90)
        val next = assertNotNull(sounds.touches.play(purr))
        assertEquals(1f, small.all[1].loud)
        for (n in 0..2) { sounds.anywhere(Heard(listOf(WorldPiece.HATCH, WorldPiece.CAUGHT, WorldPiece.DOOR_OPEN)[n])); until("$n") { small.all.size == 3 + n } }
        until("the purr to give way") { small.all[1].faded == 80 }
        assertNull(next.heard())
    }
}
