package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The buddy thinks again while somebody looks at it: it is to be at another place, or in another of its houses, and it walks there. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenAgainTest {
    private val sheet = BuddySheet(
        key = "s", size = 32, frames = listOf(listOf("a")), palette = mapOf("a" to "#112233"),
        clips = mapOf("now" to listOf(listOf(0.0, 560.0)), "walk" to listOf(listOf(0.0, 130.0), listOf(0.0, 110.0), listOf(0.0, 130.0), listOf(0.0, 110.0))),
    )
    private val state = MutableStateFlow(BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "painting", settled = true))), sheet = sheet))
    private val oak = GardenGround(stand = 286 to 234, across = 124..890, down = 226..252)
    /** Before the doors of two of its houses: there it is in them. */
    private val library = oak.copy(stand = 396 to 217, stops = listOf(396), right = false, door = true)
    private val hall = library.copy(stand = 602 to 217, stops = listOf(602))
    private var view = 200..700
    private var life: Job? = null

    private fun TestScope.stroll(on: GardenGround): GardenStroll = GardenStroll({ currentTime }, { 0.5f }).also { it.looks = { view }; it.sits = { true }; it.put(on); lives(it, on) }
    private fun TestScope.lives(s: GardenStroll, on: GardenGround) { life?.cancel(); runCurrent(); life = backgroundScope.launch { s.live(state, on) }; runCurrent() }
    private fun TestScope.until(s: GardenStroll, most: Long, what: String, done: (GardenSpot) -> Boolean): List<GardenSpot> {
        val from = currentTime
        val way = mutableListOf(s.at.value!!)
        while (!done(way.last())) {
            assertTrue(currentTime - from < most, "$what: not within $most ms, ${way.last()}")
            advanceTimeBy(4); runCurrent()
            s.at.value!!.let { if (it != way.last()) way += it }
        }
        return way
    }
    private fun List<GardenSpot>.isAWay() { for ((a, b) in zipWithNext()) assertTrue(abs(a.x - b.x) <= 1 && abs(a.y - b.y) <= 1, "$a to $b") }
    /** Up to a door, and down from it, it goes right before that, and not along the wall. */
    private fun List<GardenSpot>.isOnGrass() { for (it in this) assertTrue(it.y >= 226 || it.x == 396 || it.x == 602, "along the wall: $it") }

    @Test
    fun `it walks to a new place and does not jump there`() = runTest {
        val s = stroll(oak)
        advanceTimeBy(3_000); runCurrent()
        assertEquals(286 to 234, s.at.value!!.run { x to y })
        val meadow = oak.copy(stand = 480 to 248)
        lives(s, meadow)
        val way = until(s, 15_000, "it is there") { it.x to it.y == meadow.stand }
        way.isAWay()
        assertTrue(way.drop(1).dropLast(1).all { it.clip == BuddyClips.WALK && it.mirrored } && way.none { it.inside }, "on its feet")
        // And there it stays.
        repeat(200) { advanceTimeBy(100); runCurrent(); assertEquals(meadow.stand, s.at.value!!.run { x to y }) }
    }

    @Test
    fun `at the edge of what they see it walks there as well`() = runTest {
        for (x in listOf(670, 230)) {
            val s = stroll(oak.copy(stand = 450 to 240))
            advanceTimeBy(3_000); runCurrent()
            lives(s, oak.copy(stand = x to 240))
            until(s, 20_000, "at $x") { it.x to it.y == x to 240 }.isAWay()
            repeat(50) { advanceTimeBy(100); runCurrent(); assertEquals(x to 240, s.at.value!!.run { x to y }) }
        }
    }

    @Test
    fun `from one of its houses it walks to the next`() = runTest {
        val s = stroll(library)
        advanceTimeBy(2_000); runCurrent()
        assertTrue(s.at.value!!.inside)
        lives(s, hall)
        val way = until(s, 15_000, "in the next") { it.inside && it.x == 602 }
        way.isAWay()
        way.isOnGrass()
        assertFalse(way.drop(1).dropLast(1).any { it.inside }, "they see it on its way")
        assertTrue(way.size > 200, "${way.size} steps")
        repeat(100) { advanceTimeBy(100); runCurrent(); assertTrue(s.at.value!!.run { inside && x == 602 }) }
    }

    @Test
    fun `where nobody sees that way it is in the next at once`() = runTest {
        view = 760..880
        val s = stroll(library)
        advanceTimeBy(1_000); runCurrent()
        lives(s, hall)
        val seen = until(s, 3_000, "in the next") { it.inside && it.x == 602 }
        assertTrue(seen.none { !it.inside && it.x in view }, "$seen")
    }

    @Test
    fun `in the same house it stays in there, also when that has grown a little`() = runTest {
        val s = stroll(library)
        advanceTimeBy(1_000); runCurrent()
        for (other in listOf(library.copy(across = 124..880), library.copy(stand = 398 to 217, stops = listOf(398)))) {
            lives(s, other)
            repeat(50) { advanceTimeBy(20); runCurrent(); assertTrue(s.at.value!!.inside, "$other") }
        }
    }

    @Test
    fun `out of its door it is on the grass first, wherever it goes then`() = runTest {
        for (to in listOf(oak, oak.copy(stand = 640 to 250, stops = listOf(640)), oak.copy(stand = 396 to 248, stops = listOf(396)))) {
            val s = stroll(library)
            advanceTimeBy(1_000); runCurrent()
            lives(s, to)
            val way = until(s, 15_000, "at ${to.stand}") { !it.inside && it.x to it.y == to.stand }
            way.isAWay()
            way.isOnGrass()
        }
    }
}
