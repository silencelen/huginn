package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenFetch
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenGlance
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenThrow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A ball that is thrown while the buddy naps and does not feel like playing: it looks at that, and lies down again. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenGlanceTest {
    private val rows = 226..252
    private val lay = 310 to 248
    private val lies = GardenSpot(286, 240)
    /** So long it has its eyes open, and shuts them. */
    private val peeks = 2_720L

    private fun glance(to: Int, from: Int = lay.first, up: Int = 0, high: Int = 44, child: GardenSpot = lies, looks: Long = peeks) = GardenGlance(lay.second, GardenThrow(from, up, to, high), child, looks)
    private fun GardenGame.all(from: Long = 0): List<Pair<Long, GardenGame.Moment>> =
        buildList { var ms = from; while (true) { val it = at(ms); add(ms to it); if (it.over) return@buildList; ms += 16; check(ms < 60_000) { "it never ends" } } }

    @Test
    fun `the ball flies and rolls as any other`() {
        for (to in listOf(200, 296, 386, 420)) for ((up, high) in listOf(0 to 44, 30 to 14, 12 to 70)) {
            val (glance, fetch) = glance(to, 306, up, high) to GardenFetch(lay, GardenThrow(306, up, to, high), lies, rows, 35f)
            val flies = glance.all().takeWhile { it.second.ball!!.rolls }
            assertTrue(flies.size > 60, "to $to: ${flies.size}")
            for ((ms, it) in flies) assertEquals(fetch.at(ms).ball, it.ball, "to $to, $ms ms")
        }
    }

    @Test
    fun `it lies where it lay, and as the ball is still it looks at that once`() {
        for ((to, right) in listOf(386 to true, 200 to false)) for (was in listOf(true, false)) {
            val all = glance(to, child = lies.copy(mirrored = was)).all()
            assertTrue(all.all { (_, it) -> it.child.run { x to y to up } == (286 to 240 to 0) && it.child.clip != BuddyClips.WALK }, "it does not go anywhere")
            val (rolls, still) = all.partition { it.second.ball!!.rolls }
            assertTrue(rolls.all { (_, it) -> it.child.clip == BuddyClips.NOW && it.child.mirrored == was }, "a ball that flies does not wake it")
            val looks = still.dropLast(1)
            assertTrue(looks.all { (_, it) -> it.child.clip == BuddyClips.PEEKS && it.child.mirrored == right }, "to $to: turned to that: ${looks.map { it.second.child }.distinct()}")
            assertTrue(looks.size * 16 in peeks - 32..peeks + 32, "once: ${looks.size * 16} ms")
            assertEquals(BuddyClips.NOW, still.last().second.child.clip)
            assertTrue(still.all { (_, it) -> it.ball == GardenGame.Ball(to, lay.second) }, "and there the ball stays")
        }
    }

    @Test
    fun `that is no game anybody has played`() {
        val glance = glance(386)
        assertEquals(GardenGame.Kind.BALL, glance.kind)
        assertNull(glance.played)
        assertTrue(glance.all().none { (_, it) -> it.won || it.hearts != null || it.dust != null || it.hides || it.air }, "it is not glad of it either")
    }

    @Test
    fun `right before its nose it looks at it as it lies`() {
        for (was in listOf(true, false)) assertTrue(glance(286, child = lies.copy(mirrored = was)).all().all { it.second.child.mirrored == was })
    }

    @Test
    fun `woken while the ball flies it does not look at it any more, and that rolls to its end`() {
        val glance = glance(386)
        assertTrue(glance.at(500).ball!!.rolls)
        glance.wakes(500)
        val all = glance.all(500)
        assertEquals(GardenGame.Ball(386, 248), all.last().second.ball)
        assertTrue(all.size > 60 && all.all { it.second.child.clip == BuddyClips.NOW })
        assertTrue(all.dropLast(1).all { it.second.ball!!.rolls }, "it is over as the ball is still")
    }

    @Test
    fun `woken as it looks that is the end of it`() {
        val glance = glance(386)
        val ms = glance.all().first { it.second.child.clip == BuddyClips.PEEKS }.first + 900
        assertFalse(glance.at(ms).over)
        glance.wakes(ms)
        glance.at(ms).run { assertTrue(over); assertEquals(BuddyClips.NOW to true, child.clip to child.mirrored); assertEquals(386, ball!!.x) }
    }

    @Test
    fun `one that has no picture of that sleeps on`() {
        val all = glance(386, looks = 0).all()
        assertTrue(all.all { it.second.child.clip == BuddyClips.NOW } && all.dropLast(1).all { it.second.ball!!.rolls })
    }

    // ------------------------------------------------------------ in its garden

    private val sheet = BuddySheet(
        key = "s", size = 32, frames = listOf(listOf("a")), palette = mapOf("a" to "#112233"),
        clips = mapOf("now" to listOf(listOf(0.0, 560.0)), "walk" to listOf(listOf(0.0, 130.0), listOf(0.0, 110.0)), "peeks" to listOf(listOf(0.0, 260.0), listOf(0.0, 1100.0), listOf(0.0, 140.0), listOf(0.0, 900.0), listOf(0.0, 320.0))),
    )
    private val naps = BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "napping", settled = true, keen = false))), sheet = sheet)
    private val state = MutableStateFlow(naps)
    private var view = 226..346
    private var chance: () -> Float = { 0.5f }
    private val told = mutableListOf<GardenPlayed>()

    private fun TestScope.lives(): GardenStroll = GardenStroll({ currentTime }, { chance() }).also { s ->
        s.looks = { view }
        s.sits = { true }
        s.played = { told += it }
        val ground = GardenGround(stand = 286 to 240, across = 124..890, down = rows)
        s.put(ground)
        backgroundScope.launch { s.live(state, ground) }
        runCurrent()
    }

    @Test
    fun `nobody hears of it, and it naps on where it was`() = runTest {
        val s = lives()
        advanceTimeBy(500)
        assertTrue(s.begin(state.value, comes = false) { at, _ -> glance(386, child = at) })
        while (s.play.value != null) { advanceTimeBy(16); runCurrent(); assertEquals(286 to 240, s.at.value!!.run { x to y }); check(currentTime < 20_000) }
        assertTrue(currentTime in 4_500..6_500, "$currentTime ms")
        assertTrue(told.isEmpty())
        assertTrue(s.plays(state.value), "and once more")
        repeat(400) { advanceTimeBy(50); runCurrent(); assertEquals(286 to 240 to BuddyClips.NOW, s.at.value!!.run { x to y to clip }) }
    }

    @Test
    fun `it comes along in its nap, and lies there until they go on`() = runTest {
        chance = Random(3)::nextFloat
        val s = lives()
        s.naps = { true }
        advanceTimeBy(500)
        view = 500..620
        while (s.at.value!!.x !in 530..590 || s.at.value!!.clip != BuddyClips.NOW) { advanceTimeBy(50); runCurrent(); check(currentTime < 20_000) { "it does not come: ${s.at.value}" } }
        val lies = s.at.value!!.run { x to y }
        repeat(600) { advanceTimeBy(100); runCurrent(); assertEquals(lies to BuddyClips.NOW, s.at.value!!.run { x to y to clip }, "$currentTime ms") }
        // Where its place is in view again it lies there.
        view = 226..346
        while (s.at.value!!.run { x to y } != 286 to 240) { advanceTimeBy(50); runCurrent(); check(currentTime < 100_000) { "it does not go back: ${s.at.value}" } }
        // Up again it goes about as ever.
        s.naps = { false }
        view = 500..620
        while (s.at.value!!.x !in 530..590 || s.at.value!!.clip != BuddyClips.NOW) { advanceTimeBy(50); runCurrent() }
        val was = s.at.value!!.x
        repeat(600) { advanceTimeBy(100); runCurrent(); if (s.at.value!!.x != was) return@runTest }
        error("it stands there for a minute")
    }

    @Test
    fun `it does not come in to them for it, as it does for a ball it runs after`() = runTest {
        val s = lives()
        advanceTimeBy(500)
        // They look at the other end of all this just now.
        view = 400..520
        var from: GardenSpot? = null
        assertTrue(s.begin(state.value, comes = false) { at, _ -> glance(480, child = at).also { from = at } })
        assertEquals(286, assertNotNull(from).x)
        assertEquals(286, s.at.value!!.x)
        s.stops()
        assertTrue(s.begin(state.value) { at, pace -> GardenFetch(lay, GardenThrow(lay.first, 0, 480, 44), at, rows, pace).also { from = at } })
        assertEquals(400 - GardenStroll.BODY, from!!.x)
    }
}
