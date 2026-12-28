package com.silencelen.huginn

import com.silencelen.huginn.ui.SoundOrder
import com.silencelen.huginn.ui.SoundTurn.BIG
import com.silencelen.huginn.ui.SoundTurn.ITSELF
import com.silencelen.huginn.ui.SoundTurn.TOUCHED
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Who of the small sounds goes first, and how many of them there are at once. */
@OptIn(ExperimentalCoroutinesApi::class)
class SoundOrderTest {
    private var ms = 1_000L
    private val order = SoundOrder { ms }
    private val gone = mutableListOf<String>()
    private fun comes(what: String, turn: com.silencelen.huginn.ui.SoundTurn) = order.comes(what, turn)?.also { it.gives { gone += what } }

    @Test
    fun `three are heard at once and for another one the oldest of the least gives way`() {
        val step = assertNotNull(comes("step", ITSELF))
        assertNotNull(comes("ball", TOUCHED))
        assertNotNull(comes("rung", ITSELF))
        assertEquals(3, order.many)
        assertNotNull(comes("tap", TOUCHED))
        assertEquals(listOf("step"), gone)
        assertNotNull(comes("door", TOUCHED))
        assertEquals(listOf("step", "rung"), gone)
        assertNull(comes("lantern", ITSELF), "what happens by itself takes nobody's place who has touched something")
        assertNotNull(comes("bush", TOUCHED))
        assertEquals(listOf("step", "rung", "ball"), gone, "of three alike it is the oldest")
        assertEquals(3, order.many)
        order.ends(step)
        assertEquals(3, order.many, "who has given way is not among them any more")
    }

    @Test
    fun `whoever is over leaves room and has nobody go`() {
        val all = listOf("a", "b", "c").map { assertNotNull(comes(it, TOUCHED)) }
        order.ends(all[1])
        assertNotNull(comes("d", TOUCHED))
        assertEquals(emptyList(), gone)
    }

    @Test
    fun `while something big is heard nothing begins by itself and a touch is heard`() {
        val hatches = assertNotNull(comes("hatch", BIG))
        assertNull(comes("step", ITSELF))
        assertNotNull(comes("tap", TOUCHED))
        assertNotNull(comes("tap again", TOUCHED))
        assertNotNull(comes("and again", TOUCHED))
        assertEquals(listOf("tap"), gone, "and the big one does not give way for that")
        order.ends(hatches)
        assertNotNull(comes("raven", BIG))
        assertNotNull(comes("work", BIG))
        assertNotNull(comes("treasure", BIG))
        assertNull(comes("tap 4", TOUCHED), "three big ones leave no room")
    }

    @Test
    fun `none is heard twice in a moment`() {
        assertNotNull(comes("tap", TOUCHED))
        ms += 79
        assertNull(comes("tap", TOUCHED))
        assertNotNull(comes("ball", TOUCHED), "another one is")
        ms += 1
        assertNotNull(comes("tap", TOUCHED), "it counts from the one that was heard")
    }

    @Test
    fun `a whole tune waits for the end of another one and of those that wait the last has the place`() = runTest(UnconfinedTestDispatcher()) {
        val first = assertNotNull(order.waits("work"))
        val party = async { order.waits("party") }
        val treasure = async { order.waits("treasure") }
        assertTrue(party.isCompleted, "somebody has come after it")
        assertNull(party.await())
        assertFalse(treasure.isCompleted)
        assertNotNull(comes("tap", TOUCHED), "nobody else waits")
        assertNull(comes("step", ITSELF), "it is something big, too")
        order.ends(first)
        val second = assertNotNull(treasure.await())
        // For no longer than that: it has been long ago by then.
        val late = async { order.waits("work") }
        advanceTimeBy(SoundOrder.WAITS_MS - 1)
        assertFalse(late.isCompleted)
        advanceTimeBy(2)
        assertNull(late.await())
        order.ends(second)
        assertEquals(1, order.many, "and it does not come after that")
        assertNull(order.waits("treasure"), "nor is one of these heard twice in a moment")
        ms += 80
        assertNotNull(order.waits("treasure"))
    }

    @Test
    fun `what breaks off goes and does not come any more`() = runTest(UnconfinedTestDispatcher()) {
        val party = assertNotNull(order.waits("party"))
        party.gives { gone += "party" }
        assertFalse(party.gone)
        val again = async { order.waits("party") }
        assertFalse(again.isCompleted)
        order.goes("work")
        assertEquals(emptyList(), gone)
        order.goes("party")
        assertEquals(listOf("party"), gone)
        assertTrue(party.gone && again.isCompleted)
        assertNull(again.await())
    }

    @Test
    fun `whoever has a place already gives that for the next and nobody else goes`() {
        val purr = assertNotNull(comes("purr", TOUCHED))
        assertNotNull(comes("ball", TOUCHED))
        assertNotNull(comes("door", TOUCHED))
        assertNull(order.comes("purr", TOUCHED, instead = purr), "it has only just begun")
        assertEquals(3, order.many)
        ms += 80
        assertNotNull(order.comes("purr", TOUCHED, instead = purr))
        assertEquals(emptyList(), gone)
        assertEquals(3, order.many)
    }

    @Test
    fun `whoever says late how it goes goes at once`() {
        val early = assertNotNull(order.comes("a", ITSELF))
        repeat(3) { comes("b$it", TOUCHED) }
        early.gives { gone += "a" }
        assertEquals(listOf("a"), gone)
    }

    @Test
    fun `what goes on behind them steps back for what somebody does and not for what happens by itself`() = runTest(UnconfinedTestDispatcher()) {
        val heard = mutableListOf<Boolean>()
        order.fills.onEach { heard += it }.launchIn(backgroundScope)
        val step = assertNotNull(comes("step", ITSELF))
        assertEquals(listOf(false), heard)
        val (a, b) = assertNotNull(comes("tap", TOUCHED)) to assertNotNull(comes("found", BIG))
        order.ends(a)
        assertEquals(listOf(false, true), heard)
        order.ends(b)
        assertEquals(listOf(false, true, false), heard)
        order.ends(step)
        assertEquals(listOf(false, true, false), heard)
        // What may be over in a moment says itself whether it is worth that.
        val c = assertNotNull(order.comes("purr", TOUCHED, fills = false))
        assertEquals(3, heard.size)
        order.fills(c)
        assertEquals(listOf(false, true, false, true), heard)
        order.ends(c)
        order.fills(c)
        assertEquals(listOf(false, true, false, true, false), heard)
    }
}
