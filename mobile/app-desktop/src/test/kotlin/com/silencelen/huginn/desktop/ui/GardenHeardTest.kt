package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenToy
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenLand
import com.silencelen.huginn.ui.GardenSound
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.buddy.GardenSounds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What is to be heard in the garden: where they are in it, and what they see the buddy do there. */
@OptIn(ExperimentalTestApi::class)
class GardenHeardTest : GardenRig() {
    /** Each of the small ones by its name, in the order in which they came. */
    private val heard = CopyOnWriteArrayList<String>()
    private val names = List(8) { "hop $it" to GardenSound.hop(it) } + ("sinks" to GardenSound.sinks()) + List(8) { "step" to GardenSound.step(it) }
    private val small = object : TunePlayer {
        override fun play(samples: ShortArray): TuneRun? { heard += names.first { it.second contentEquals samples }.first; return null }
    }
    private val endless = object : EndlessPlayer { override suspend fun play(sound: EndlessSound) { awaitCancellation() } }
    private val around: GardenAround? get() = sounds!!.around.value

    private fun ComposeUiTest.listens(there: Boolean = true) {
        sounds = GardenSounds(endless, small)
        scope.launch { sounds!!.follow(flowOf(true)) }
        far = true
        if (there) trip = fires.copy(games = listOf(stones, roast))
        show()
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
    }
    private var stones = GardenToy("stones", at = listOf(770, 154), right = true, hops = listOf(784, 796, 806, 814).map { listOf(it, 144) }, sheets = mapOf("pebble" to "pebble"))
    private val roast = GardenToy(
        "roast", at = listOf(740, 154), right = false, things = listOf(GardenWith("hearth", listOf(712, 150), sheet = "hearth"), GardenWith("fire", listOf(712, 148), sheet = "fire")),
        sheets = mapOf("mallow" to "mallow", "stick" to "stick"),
    )

    @Test
    fun `it is the land they see that is heard and a fire while that is in view`() = runComposeUiTest {
        listens()
        watch(6_000, "its fire") { around?.fire == true }
        assertEquals(GardenAround(mapOf(GardenLand.SEA to 1f), fire = true), around)
        press(Key.MoveHome)
        assertEquals(GardenAround(mapOf(GardenLand.HOME to 1f)), around)
        // Under way there is some of both.
        visit.play(GardenGame.Kind.STONES)
        watch(6_000, "both") { around!!.lands.size == 2 }
        watch(6_000, "the sea again") { around!!.lands.keys == setOf(GardenLand.SEA) }
    }

    @Test
    fun `nothing of that is heard in a house nor once they have gone`() = runComposeUiTest {
        listens()
        watch(6_000, "the sea") { around?.lands?.keys == setOf(GardenLand.SEA) }
        visit.goInto("library")
        watch(6_000, "in the library") { around == GardenAround() }
        assertTrue(around!!.silent)
        visit.leave()
        watch(6_000, "outside again") { around?.lands?.isNotEmpty() == true }
        // By the hearth in its hut there is that, and nothing of it from further away.
        visit.goInto("hut")
        watch(6_000, "in its hut") { around?.lands?.isEmpty() == true }
        press(Key.MoveHome)
        assertTrue(around!!.silent, "$around")
        repeat(6) { press(Key.DirectionRight); if (around!!.fire) return@repeat }
        press(Key.MoveEnd)
        open = false
        settle()
        assertEquals(null, around)
    }

    @Test
    fun `a storm is heard and winter is`() = runComposeUiTest {
        weather = GardenPicture.STORM
        season = GardenPicture.WINTER
        night = true
        listens()
        watch(6_000, "that") { around?.weather == GardenPicture.STORM }
        assertTrue(around!!.winter && around!!.night)
    }

    @Test
    fun `each time a stone touches the water that is heard and the last time it goes under`() = runComposeUiTest {
        listens()
        until("the stones") { keeper.state.value.ready(GardenGame.Kind.STONES) != null }
        visit.play(GardenGame.Kind.STONES)
        watch(20_000, "it holds one") { there("stone") }
        heard.clear()
        tap("hand")
        // As fast as for people: the sounds are made meanwhile, and one that comes too late is left out. On a busy machine that was each hop.
        watch(8_000, "it is under", look = { Thread.sleep(16) }) { there("rings") && !there("stone") }
        until("that is heard") { "sinks" in heard }
        val hops = heard.toList()
        assertEquals("sinks", hops.last(), "$hops")
        assertEquals(List(hops.size - 1) { "hop $it" }, hops.dropLast(1))
        assertTrue(hops.size in 2..4, "$hops")
    }

    @Test
    fun `its steps are heard in the snow`() = steps(GardenPicture.WINTER) { assertTrue(it in 6..12, "$it") }

    @Test
    fun `and not on the grass`() = steps("summer") { assertEquals(0, it) }

    /** It walks 60 columns before their eyes, to where it throws stones. */
    private fun steps(at: String, check: (Int) -> Unit) = runComposeUiTest {
        season = at
        stones = stones.copy(at = listOf(700, 154), hops = listOf(714, 726, 736, 744).map { listOf(it, 144) })
        listens()
        until("the stones") { keeper.state.value.ready(GardenGame.Kind.STONES) != null }
        heard.clear()
        visit.play(GardenGame.Kind.STONES)
        watch(20_000, "it holds one", look = { Thread.sleep(3) }) { there("stone") }
        check(heard.count { it == "step" })
        assertEquals(emptyList(), heard.filter { it != "step" })
    }
}
