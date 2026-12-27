package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenSounds
import kotlinx.coroutines.awaitCancellation
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** On Sundays the buddy plays music with two of the old ones: how they stand there, what is heard of it, and that somebody can play with it all the same. */
@OptIn(ExperimentalTestApi::class)
class GardenSundayTest : GardenRig() {
    private fun ComposeUiTest.looksAt() = 140 + (size.width.value / 2f - left("silo")) / PX
    private fun ComposeUiTest.isAt(column: Int) = there("it") && abs(column("it") - column) < 2
    private fun ComposeUiTest.old() = listOf(1, 2).filter { there("with.old-$it") }
    private fun ComposeUiTest.nests() = listOf(1, 2).filter { there("elder$it") }
    private fun ComposeUiTest.focused(what: String) = there(what) && node(what).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true

    /** As the server says it in both of its answers. */
    private fun at(on: GardenBusy?) {
        atHome = on
        val feels = BuddyMood(pose = if (on == null) "idle" else "humming", mood = "content", energy = 64, settled = on != null, stroll = true)
        buddy.value = there.copy(view = there.view!!.copy(busy = on?.let { BuddyBusy(it.does, it.right) }, buddy = there.view!!.buddy!!.copy(mood = feels)))
    }
    private fun ComposeUiTest.here(on: GardenBusy? = plays, moves: Boolean = true) {
        at(on)
        show(moves)
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
        if (on != null) until("what they have with them") { on.things.all { it.id in keeper.state.value.things } }
    }
    private fun hears(on: GardenBusy?) {
        at(on)
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.run { garden!!.busy != on || on?.things.orEmpty().any { it.id !in things } }) { check(System.nanoTime() < end) { "nobody has heard of $on" }; Thread.sleep(3) }
    }

    // ------------------------------------------------------------ all three of them

    @Test
    fun `whoever comes finds the three at it and the two nests are empty`() = runComposeUiTest {
        thoughts = listOf("rain")
        here()
        assertTrue(isAt(178) && inView("it"))
        assertEquals(listOf(1, 2), old())
        assertEquals(214f, column("with.old-2"), 1f)
        assertEquals(246f, column("with.old-1"), 1f)
        assertTrue(inView("with.old-1") && inView("with.old-2"), "all of them are in view: they look at ${looksAt()}")
        for (what in listOf("drum", "horn", "notes", "guitar")) assertTrue(there("with.$what"), what)
        // Their feet are where those of the buddy would be.
        assertEquals(spot(0, 155).y - 1, feet("with.old-1"), 1f)
        assertEquals(emptyList<Int>(), nests())
        assertFalse(there("sign.Tavupath") || there("sign.Wauvimi"), "their names are not written up there")
        repeat(60) { pass(300); assertTrue(isAt(178) && old().size == 2 && !there("tale"), "nothing else is on its mind") }
        // It is over: they sit up there again.
        hears(null)
        until("their nests") { nests() == listOf(1, 2) }
        assertEquals(emptyList<Int>(), old())
        assertTrue(there("sign.Tavupath"))
    }

    @Test
    fun `a press on one of the old ones pets it and says who it was and so does a key`() = runComposeUiTest {
        here()
        assertEquals("Wauvimi" to "Pet Wauvimi", node("with.old-1").fetchSemanticsNode().config.let { it[SemanticsProperties.ContentDescription].single() to it[SemanticsActions.OnClick].label })
        assertTrue(canBeHeard("with.old-1"))
        tap("with.old-1")
        assertEquals(GardenCard.Elder(1), visit.card)
        assertEquals("Wauvimi", node("card").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
        assertTrue(feet("with.old-1") <= node("card").fetchSemanticsNode().positionInRoot.y + 1, "it is over that, and not behind it")
        assertEquals(0, pets)
        tap("card.close")
        var tabs = 0
        while (!focused("with.old-2")) { press(Key.Tab); check(++tabs < 24) { "no way there by key" } }
        press(Key.Enter)
        assertEquals(GardenCard.Elder(2), visit.card)
    }

    @Test
    fun `where nothing moves they stand there all the same`() = runComposeUiTest {
        here(moves = false)
        assertTrue(isAt(178) && old() == listOf(1, 2) && nests().isEmpty() && there("with.drum") && there("with.guitar"))
        tap("with.old-2")
        assertEquals(GardenCard.Elder(2), visit.card)
    }

    @Test
    fun `in a window as narrow as a phone all of them are in view also when their pictures come later`() = runComposeUiTest {
        size = DpSize(312.dp, TALL.dp)
        lacks = setOf("old-1", "old-2")
        at(plays)
        show()
        assertEquals(emptyList<Int>(), old())
        lacks = emptySet()
        keeper.look()
        until("the two old ones") { old().size == 2 }
        for (who in listOf("it", "with.old-1", "with.old-2")) assertTrue(whole(who), "$who, and they look at ${looksAt()}")
    }

    @Test
    fun `whoever sees it set off for that goes along to where all of them are in view`() = runComposeUiTest {
        here(null)
        assertTrue(isAt(stand[0]))
        press(Key.DirectionLeft)
        pass(1_500)
        assertTrue(looksAt() + 60 < 246, "${looksAt()}")
        hears(plays)
        watch(20_000, "it plays") { there("with.guitar") }
        pass(1_500)
        assertTrue(inView("it") && inView("with.old-1") && inView("with.old-2"), "they look at ${looksAt()}")
    }

    // ------------------------------------------------------------ somebody plays with it

    @Test
    fun `its ball takes it away from that and the old ones play on until it is back`() = runComposeUiTest {
        toys = true
        here()
        until("its toys") { keeper.state.value.run { bush != null && ball != null && lifted != null } }
        val both: () -> Unit = { assertEquals(listOf(1, 2), old()); assertTrue(there("with.drum") && there("with.horn") && nests().isEmpty()) }
        visit.play(GardenGame.Kind.BALL)
        watch(20_000, "it runs", look = both) { !there("with.guitar") && !there("with.notes") && abs(column("it") - 178) > 20 }
        watch(20_000, "it has brought it", look = both) { played.isNotEmpty() }
        watch(30_000, "it plays again", look = both) { isAt(178) && there("with.guitar") }
        visit.play(GardenGame.Kind.HIDE)
        until("the bushes") { there("bush0") }
        both()
        assertFalse(there("with.guitar"))
        var n = 0
        while (there("bush0")) { tap("bush$n"); check(++n <= 4) { "it is behind none of them" } }
        watch(9_000, "it is found", look = both) { played.size == 2 }
        watch(30_000, "it plays again", look = both) { isAt(178) && there("with.guitar") }
    }

    @Test
    fun `put down somewhere else it leaves them to it`() = runComposeUiTest {
        toys = true
        here()
        until("its toys") { keeper.state.value.lifted != null }
        visit.play(GardenGame.Kind.LIFT)
        until("the button") { there("puts") }
        assertTrue(old() == listOf(1, 2) && !there("with.guitar"))
        pull(-50)
        pass(1_200)
        tap("puts")
        watch(9_000, "it is down") { played.isNotEmpty() }
        pass(4_000)
        val at = column("it")
        assertTrue(at < 165, "$at")
        repeat(20) { pass(500); assertEquals(at, column("it"), 1.5f); assertTrue(old() == listOf(1, 2) && nests().isEmpty() && there("with.drum") && !there("with.guitar")) }
        hears(null)
        until("their nests") { nests() == listOf(1, 2) }
        assertEquals(emptyList<Int>(), old())
    }

    // ------------------------------------------------------------ what is heard

    private val endless = object : EndlessPlayer { override suspend fun play(sound: EndlessSound) { awaitCancellation() } }
    private val loud = CopyOnWriteArrayList<ShortArray>()
    private val player = object : TunePlayer {
        override fun play(samples: ShortArray): TuneRun { loud += samples; return object : TuneRun { override fun heard(): Int = 0; override fun stop() {} } }
    }
    private val around: GardenAround? get() = sounds!!.around.value

    @Test
    fun `its tune is heard there for as long as they see them play`() = runComposeUiTest {
        sounds = GardenSounds(endless, player)
        works = 4
        toys = true
        here()
        watch(20_000, "its tune", look = { Thread.sleep(1) }) { around?.music?.id == "t0" }
        assertFalse(around!!.silent)
        press(Key.MoveHome)
        assertNull(around!!.music, "nothing of it from further away")
        press(Key.MoveEnd)
        assertEquals("t0", around!!.music?.id)
        // Its guitar is not there while it runs after something.
        until("its toys") { keeper.state.value.ball != null }
        visit.play(GardenGame.Kind.BALL)
        watch(20_000, "it runs") { !there("with.guitar") }
        pass(50)
        assertNull(around!!.music)
        watch(40_000, "it plays again") { isAt(178) && there("with.guitar") }
        pass(50)
        assertEquals("t0", around!!.music?.id)
        runOnUiThread { visit.goInto("library") }
        until("the library") { there("room") }
        assertNull(around!!.music)
        runOnUiThread { visit.leave() }
        until("the garden") { there("silo") }
        assertEquals("t0", around!!.music?.id)
        assertEquals(1, asked.count { it == "/v1/garden/works/t0" }, "nobody asks for it each time")
        // Another one, and none.
        hears(plays.copy(tune = "t1"))
        watch(20_000, "the other one", look = { Thread.sleep(1) }) { around?.music?.id == "t1" }
        hears(plays.copy(tune = null))
        pass(500)
        assertNull(around!!.music)
        assertEquals(0, loud.size)
    }

    @Test
    fun `where that tune cannot be had it is asked for again`() = runComposeUiTest {
        sounds = GardenSounds(endless, player)
        lacks = setOf("tune")
        here()
        until("it is asked for") { asked.any { it == "/v1/garden/works/t0" } }
        pass(1_000)
        assertNull(around!!.music)
        lacks = emptySet()
        keeper.look()
        watch(20_000, "its tune", look = { Thread.sleep(1) }) { around?.music?.id == "t0" }
    }

    @Test
    fun `a press on its guitar has them hear that tune by itself`() = runComposeUiTest {
        visit = visits(player)
        here()
        until("its guitar") { there("guitar") }
        tap("guitar")
        until("it is played") { visit.tunes!!.on == "t0" && loud.isNotEmpty() }
        assertTrue(loud.single().size > TuneSound.RATE / 2)
        assertNull(visit.card)
        tap("guitar")
        assertNull(visit.tunes!!.on)
    }
}
