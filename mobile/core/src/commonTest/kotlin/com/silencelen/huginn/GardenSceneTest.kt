package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenFound
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenScene
import com.silencelen.huginn.ui.BUDDY_SIZE_MAX
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenFetch
import com.silencelen.huginn.ui.GardenFinding
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStretch
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenThrow
import com.silencelen.huginn.ui.GardenTime
import com.silencelen.huginn.ui.GardenWay
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What it gets up to by itself: it is on its swing, somebody comes upon it at that, and it goes on. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenSceneTest {
    private val json = Json { ignoreUnknownKeys = true }

    /** On a swing at column 240 over row 236: to the one side, to the other, and through the middle again. */
    private val scene = GardenScene(
        seq = 7, still = 1_000,
        way = listOf(
            GardenLeg(listOf(240, 236), 500, clip = "sits", high = 10, right = true), GardenLeg(listOf(240, 236), 0, clip = "sits", high = 10, right = true),
            GardenLeg(listOf(262, 236), 500, clip = "cheers", high = 22, right = true), GardenLeg(listOf(262, 236), 0, clip = "cheers", high = 22, right = true),
            GardenLeg(listOf(240, 236), 500, clip = "sits", high = 10, right = false), GardenLeg(listOf(240, 236), 0, clip = "sits", high = 10, right = false),
            GardenLeg(listOf(218, 236), 500, clip = "cheers", high = 22, right = false), GardenLeg(listOf(218, 236), 0, clip = "cheers", high = 22, right = false),
        ),
        found = GardenFound(
            says = "Look!", rest = 500,
            way = listOf(GardenLeg(listOf(270, 236), 400, up = 7, clip = "wow", right = false), GardenLeg(listOf(270, 236), 1_600, clip = "cheers", right = false), GardenLeg(listOf(270, 236), 460, up = 12, clip = "glad", right = false)),
        ),
    )
    private val busy = GardenBusy(does = "swings", at = listOf(240, 236), scene = scene)
    private val way = GardenWay.of(busy)
    private val finding = GardenFinding(7, GardenWay.of(scene.found!!), 500)

    private val sheet = BuddySheet(
        key = "s", size = 32, frames = listOf(listOf("a")), palette = mapOf("a" to "#112233"),
        clips = mapOf("now" to listOf(listOf(0.0, 400.0)), "walk" to listOf(listOf(0.0, 140.0), listOf(0.0, 140.0))),
    )
    private val state = MutableStateFlow(BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle"))), sheet = sheet))
    private val home = GardenGround(stand = 286 to 240, across = 124..890, down = 226..252)
    private val oak = GardenGround(stand = 240 to 236, across = 124..890, down = 226..252, stops = listOf(240), right = true, way = way)
    private var view = 100..400
    private var life: Job? = null

    private fun TestScope.stroll(): GardenStroll = GardenStroll({ currentTime }, { 0.5f }).also { it.looks = { view } }
    private val GardenStroll.spot: GardenSpot get() = at.value!!
    private fun TestScope.lives(s: GardenStroll, ground: GardenGround) {
        life?.cancel()
        runCurrent()
        life = backgroundScope.launch { s.live(state, ground) }
        runCurrent()
    }
    private fun TestScope.pass(s: GardenStroll, ms: Long, look: (GardenSpot) -> Unit = {}) {
        val end = currentTime + ms
        while (currentTime < end) { advanceTimeBy(4); runCurrent(); look(s.spot) }
    }

    @Test
    fun `a stretch of no time is no way and high up it is there from its first moment`() {
        val on = GardenWay(way, right = true)
        assertEquals(2_000, on.long)
        val at = { ms: Long -> on.at(ms).let { Triple(it.x, it.up, it.clip) } }
        assertEquals(Triple(240, 10, "sits"), at(0))
        assertEquals(Triple(240, 10, "sits"), at(499))
        assertEquals(Triple(262, 22, "cheers"), at(500))
        assertEquals(Triple(240, 10, "sits"), at(1_000))
        assertEquals(Triple(218, 22, "cheers"), at(1_999))
        assertEquals(Triple(240, 10, "sits"), at(2_000))
        // It looks where that says, wherever it goes.
        assertEquals(listOf(true, true, false, false), listOf(0L, 500L, 1_000L, 1_500L).map { on.at(it).mirrored })
    }

    @Test
    fun `where it goes up on a way of some time it gets there bit by bit`() {
        val on = GardenWay(listOf(GardenStretch(10 to 5, 1_000, clip = "wow"), GardenStretch(10 to 5, 1_000, clip = "wow", high = 20)), right = false)
        assertEquals(listOf(0, 5, 10, 20, 10), listOf(0L, 250L, 500L, 1_000L, 1_500L).map { on.at(it).up })
    }

    @Test
    fun `an older server has none and a scene without sense is none`() {
        val old = json.decodeFromString<Garden>("""{"busy":{"does":"digs","at":[1,2],"way":[{"at":[1,2],"ms":900},{"at":[9,2],"ms":900}]}}""")
        assertNull(old.busy!!.scene)
        assertEquals(emptyList(), old.left)
        assertEquals(2, GardenWay.of(old.busy!!).size)
        val new = json.decodeFromString<Garden>(
            """{"busy":{"does":"swings","at":[1,2],"scene":{"seq":3,"still":9,"way":[{"at":[1,2],"ms":900,"up":0,"high":4,"clip":"sits","right":true},{"at":[9,2],"ms":900}],
                "things":[{"id":"own-cart","at":[2,0],"front":false,"goes":true,"only":true,"sheet":"k"}],"found":{"how":"hides","says":null,"rest":5,"way":[]}}},
                "left":[{"id":"own-left-lay","at":[92,228],"room":null,"says":"Somebody has lain here.","sheet":"q"}]}""",
        )
        val on = new.busy!!.scene!!
        assertEquals(listOf(GardenStretch(1 to 2, 900, clip = "sits", high = 4, right = true), GardenStretch(9 to 2, 900)), GardenWay.of(new.busy!!))
        assertTrue(on.things.single().let { it.goes && it.only })
        assertEquals(emptyList(), GardenWay.of(on.found!!))
        assertEquals("Somebody has lain here.", new.left.single().says)
        assertEquals(emptyList(), GardenWay.of(GardenScene(way = listOf(GardenLeg(listOf(1), 900), GardenLeg(listOf(2, 3), 900)))))
    }

    @Test
    fun `in a room its way begins at the first column that is there`() {
        val inside = scene.copy(room = "library")
        assertEquals(listOf(40, 40, 62), GardenWay.of(inside, from = 200).map { it.at.first }.take(3))
        assertEquals(70, GardenWay.of(inside.found!!, from = 200).first().at.first)
        // Outside it is before the door of that house, and goes nowhere there.
        assertEquals(emptyList(), GardenWay.of(busy.copy(scene = inside)))
    }

    @Test
    fun `it swings for as long as nobody has come upon it and says how far it is`() = runTest {
        val s = stroll()
        s.put(oak)
        assertEquals(GardenTime(0, its = false), s.time.value)
        lives(s, oak)
        val times = mutableListOf<Long>()
        pass(s, 5_000) { assertTrue(s.time.value.its && !s.noticed.value); times += s.time.value.ms; assertTrue(it.x in setOf(218, 240, 262) && it.up in setOf(10, 22), "$it") }
        assertTrue(times.all { it in 0..1_999 } && times.zipWithNext().count { (a, b) -> b < a } == 2, "over and over")
    }

    @Test
    fun `once somebody comes upon it it shows that it has noticed them and goes on from there`() = runTest {
        val s = stroll()
        val noticed = mutableListOf<Long>()
        var here: GardenFinding? = null
        s.finds = { here.takeIf { noticed.isEmpty() } }
        s.found = { noticed += it }
        s.put(oak)
        lives(s, oak)
        pass(s, 700)
        assertEquals(Triple(262, 22, false), s.spot.let { Triple(it.x, it.up, s.noticed.value) })
        here = finding
        val all = mutableListOf(s.spot)
        pass(s, 2_600) { all += it; if (s.noticed.value) assertEquals(GardenTime(500, its = false), s.time.value, "all it has with it waits for it") }
        assertEquals(listOf(7L), noticed)
        // Down from its swing, and on the ground beside it.
        for ((a, b) in all.zipWithNext()) assertTrue(abs(a.x - b.x) <= 3 && abs(a.up - b.up) <= 4, "$a to $b")
        assertTrue(all.any { it.clip == "wow" && it.x == 270 } && all.any { it.clip == "cheers" && it.x == 270 && it.up == 0 } && all.last().clip == "glad", "${all.last()}")
        // And back up, to where that goes on: at half a second.
        pass(s, 120)
        assertFalse(s.noticed.value)
        assertTrue(s.time.value.let { it.its && it.ms in 500..640 }, "${s.time.value}")
        assertEquals(262 to 22, s.spot.let { it.x to it.up })
        pass(s, 9_000) { assertFalse(s.noticed.value, "once is enough") }
        assertEquals(1, noticed.size)
    }

    @Test
    fun `whoever pets it stops all of it and it goes on from there`() = runTest {
        val s = stroll()
        s.put(oak)
        lives(s, oak)
        pass(s, 700)
        state.value = state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, sheet))
        pass(s, 40)
        val (time, spot) = s.time.value to s.spot
        assertEquals(262 to 22, spot.x to spot.up)
        pass(s, 1_900) { assertEquals(time to spot, s.time.value to it, "it sits on its swing") }
        state.value = state.value.copy(act = null)
        pass(s, 100)
        assertTrue(s.time.value.ms in time.ms..time.ms + 200 && s.time.value.its)
    }

    @Test
    fun `whatever takes it away from that takes it down and all is as in the beginning`() = runTest {
        val s = stroll()
        s.put(oak)
        lives(s, oak)
        pass(s, 700)
        assertEquals(22, s.spot.up)
        assertTrue(s.begin(state.value) { at, pace -> GardenFetch(300 to 246, GardenThrow(300, 0, 250, 44), at, 226..252, pace) })
        pass(s, 40)
        assertEquals(GardenTime(0, its = false), s.time.value)
        s.letsGo()
        // That is over: it has gone home.
        val after = stroll()
        after.put(oak)
        lives(after, oak)
        pass(after, 700)
        lives(after, home)
        pass(after, 60)
        assertEquals(GardenTime(0, its = false), after.time.value)
        assertEquals(0, after.spot.up)
    }

    @Test
    fun `where nothing moves it is on its swing as far as that says`() = runTest {
        val s = stroll()
        val posed = oak.copy(still = 1_600)
        s.put(posed)
        assertEquals(GardenTime(1_600, its = true), s.time.value)
        assertEquals(Triple(218, 22, "cheers"), s.spot.let { Triple(it.x, it.up, it.clip) })
        assertFalse(s.spot.mirrored)
        s.keepUp(posed)
        assertEquals(218 to 22, s.spot.let { it.x to it.up })
        // Somewhere else it is on the grass, and what it has there is as in the beginning.
        view = 600..800
        s.keepUp(home)
        assertEquals(GardenTime(0, its = false) to 0, s.time.value to s.spot.up)
    }

    @Test
    fun `a small picture can go further than it is large but not out of all that can be shown`() {
        val drop = BuddySheet(key = "d", size = 14, frames = listOf(listOf("a")), palette = mapOf("a" to "#112233"), clips = mapOf("now" to listOf(listOf(0.0, 60.0, 0.0, -75.0), listOf(0.0, 60.0, 900.0, -900.0))))
        assertEquals(listOf(0 to -75, BUDDY_SIZE_MAX to -BUDDY_SIZE_MAX), drop.steps("now").map { it.dx to it.dy })
    }
}
