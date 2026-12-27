package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStroll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Out again at the door of a house, while they may look at something else: it comes to them, and nobody has to look for it. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenOutAgainTest {
    private val sheet = BuddySheet(
        key = "s", size = 32, frames = listOf(listOf("a")), palette = mapOf("a" to "#112233"),
        clips = mapOf("now" to listOf(listOf(0.0, 560.0)), "walk" to listOf(listOf(0.0, 130.0), listOf(0.0, 110.0), listOf(0.0, 130.0), listOf(0.0, 110.0)), "petted" to listOf(listOf(0.0, 300.0))),
    )
    private val state = MutableStateFlow(BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle"))), sheet = sheet))
    private val home = GardenGround(stand = 286 to 240, across = 124..890, down = 226..252)

    /** The doors of its houses, and one at each end of the garden. */
    private val doors = listOf(130, 396, 482, 610, 748, 886)
    private var view = 300..420
    private var middle = 360
    private var wide = 121
    private var works = false
    private var life: Job? = null

    /** They look at so many columns, with this one in the middle of them. */
    private fun look(at: Int, columns: Int = wide) { middle = at; wide = columns; view = (at - columns / 2).let { it until it + columns } }

    private fun TestScope.stroll(): GardenStroll = GardenStroll({ currentTime }, { 0.5f }).also { it.looks = { view }; it.sits = { works } }
    private val GardenStroll.spot: GardenSpot get() = at.value!!
    private val GardenSpot.place get() = x to y
    private fun TestScope.lives(s: GardenStroll, ground: GardenGround) {
        life?.cancel()
        runCurrent()
        life = backgroundScope.launch { s.live(state, ground) }
        runCurrent()
    }
    private fun TestScope.pass(s: GardenStroll, ms: Long, look: (GardenSpot) -> Unit = {}) {
        val end = currentTime + ms
        while (currentTime < end) { advanceTimeBy(8); runCurrent(); look(s.spot) }
    }
    /** Whether it is [done] by then. */
    private fun TestScope.comes(s: GardenStroll, most: Long, look: (GardenSpot) -> Unit = {}, done: () -> Boolean): Boolean {
        val end = currentTime + most
        while (!done()) { if (currentTime >= end) return false; pass(s, 8, look) }
        return true
    }

    /** It has been in there at this door for a while, and that is over now. */
    private fun TestScope.out(door: Int): GardenStroll {
        val s = stroll()
        val within = GardenGround(stand = door to 217, across = home.across, down = home.down, stops = listOf(door), right = false, door = true)
        s.put(within)
        lives(s, within)
        pass(s, 1_000)
        assertEquals(within.stand to true, s.spot.place to s.spot.inside)
        lives(s, home)
        return s
    }

    /** It is on the grass where they look, as near to the middle of that as its ground goes. */
    private fun GardenStroll.isWithThem(): Boolean =
        !spot.inside && spot.y in home.down && abs(spot.x - middle.coerceIn(home.across.first + GardenStroll.BODY, home.across.last - GardenStroll.BODY)) <= wide * GardenStroll.FOLLOW_FROM

    @Test
    fun `it comes to wherever they look out of every house and in a window of any size`() = runTest {
        val stuck = mutableListOf<String>()
        for (door in doors) for (columns in listOf(100, 120, 137, 240, 466)) for (at in 142..872 step 73) {
            look(at, columns)
            val s = out(door)
            if (!comes(s, 12_000) { s.isWithThem() }) stuck += "out at $door, and they look at $at in $columns columns: ${s.spot}"
        }
        assertTrue(stuck.isEmpty(), "${stuck.size} times it does not: ${stuck.take(4)}")
    }

    @Test
    fun `whoever sees its door at the side of what they see sees it come out there step by step`() = runTest {
        for ((door, at) in listOf(396 to 505, 396 to 287, 748 to 640)) {
            look(at, 240)
            val s = out(door)
            val way = mutableListOf(s.spot)
            assertTrue(comes(s, 12_000, look = { if (it != way.last()) way += it }) { s.isWithThem() }, "out at $door, and they look at $at: ${s.spot}")
            for ((a, b) in way.zipWithNext()) assertTrue(abs(a.x - b.x) <= 1 && abs(a.y - b.y) <= 1, "$a to $b")
            assertTrue(way.none { it.inside } && way.drop(1).all { it.clip == BuddyClips.WALK }, "on its feet")
        }
    }

    @Test
    fun `somebody works and it goes to its place also where that is at the side of what they see`() = runTest {
        works = true
        val stuck = mutableListOf<String>()
        for (door in doors) for ((columns, beside) in listOf(120 to 0, 137 to 45, 137 to -45, 240 to 90, 466 to 200, 466 to -200)) {
            look(286 + beside, columns)
            val s = out(door)
            if (!comes(s, 20_000) { s.spot.place == home.stand && !s.spot.inside }) stuck += "out at $door, and its place is $beside beside the middle of $columns columns: ${s.spot}"
        }
        assertTrue(stuck.isEmpty(), "${stuck.size} times it does not: ${stuck.take(4)}")
    }

    @Test
    fun `nor does it walk on the spot where its place comes into view at the side`() = runTest {
        works = true
        look(286, 137)
        val s = stroll()
        s.put(home)
        lives(s, home)
        // It goes along with them, and before it is there they go back so far that they see its place again.
        look(430)
        pass(s, 1_500)
        assertTrue(s.spot.clip == BuddyClips.WALK && s.spot.x > 300, "${s.spot}")
        look(332)
        var last = s.spot
        var since = currentTime
        assertTrue(comes(s, 12_000, look = {
            if (it.place != last.place || it.clip != BuddyClips.WALK) { last = it; since = currentTime }
            assertTrue(currentTime - since < 400, "it walks, and is at ${it.place} still")
        }) { s.spot.place == home.stand }, "${s.spot}")
    }

    @Test
    fun `whoever goes on while it comes out has it with them all the same`() = runTest {
        look(780, 137)
        val s = out(396)
        var last = s.spot
        fun sees(it: GardenSpot) {
            // More than a step at once it goes only where they see neither end of that.
            if (abs(it.x - last.x) > 1 || abs(it.y - last.y) > 1) assertTrue(listOf(last, it).none { at -> at.x in view.first - 14..view.last + 14 }, "$last to $it, and they see $view")
            last = it
        }
        // On and on, and never to where they see its door.
        for (at in 780 downTo 600) { look(at); pass(s, 16, ::sees) }
        assertTrue(comes(s, 8_000, ::sees) { s.isWithThem() }, "${s.spot}")
    }

    @Test
    fun `petted at its door it waits there and then comes`() = runTest {
        look(700, 137)
        val s = out(610)
        state.value = state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, sheet))
        pass(s, 300)
        val here = s.spot.place
        pass(s, 1_500) { assertEquals(here, it.place) }
        state.value = state.value.copy(act = null)
        assertTrue(comes(s, 8_000) { s.isWithThem() }, "${s.spot}")
    }
}
