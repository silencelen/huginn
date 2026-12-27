package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenClimb
import com.silencelen.huginn.ui.GardenDressing
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenFetch
import com.silencelen.huginn.ui.GardenGoing
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenHandover
import com.silencelen.huginn.ui.GardenLadder
import com.silencelen.huginn.ui.GardenLeaving
import com.silencelen.huginn.ui.GardenLift
import com.silencelen.huginn.ui.GardenLighting
import com.silencelen.huginn.ui.GardenPartying
import com.silencelen.huginn.ui.GardenSeek
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenThrow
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Up the ladder of its lookout, down again before anything that needs its feet on the grass, and what finds it on the way. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenClimbTest {
    private val foot = 921 to 226
    private val top = 921 to 155
    private val ladder = GardenLadder(foot, top)

    // ------------------------------------------------------------ the climb itself

    @Test
    fun `up it goes hand over hand and with each pull on the other side`() {
        val up = GardenClimb(ladder, foot.second, top.second)
        assertEquals(8 * GardenHandover.PULL_MS, up.long, "as one of them climbs to its nest")
        val all = (0..up.long).map(up::at)
        assertTrue(all.all { it.x == 921 && it.up == 0 && !it.inside && it.leg == null })
        assertEquals(foot.second, all.first().y)
        assertTrue(all.zipWithNext().all { (a, b) -> a.y - b.y in 0..1 }, "it is not anywhere all at once")
        assertTrue(all.dropLast(1).all { it.clip == BuddyClips.WALK && it.ladder == ladder })
        assertEquals(GardenSpot(921, 155, mirrored = true, ladder = ladder), all.last(), "there it stands")
        val sides = all.dropLast(1).chunked(GardenHandover.PULL_MS.toInt()).map { pull -> pull.map { it.mirrored }.distinct().single() }
        assertEquals(List(8) { it % 2 == 1 }, sides)
        assertTrue(all[GardenHandover.PULL_MS.toInt() - 1].y == all[GardenHandover.PULL_MS.toInt()].y, "and between two of them it rests for a moment")
    }

    @Test
    fun `down it comes the same way and stands on the grass`() {
        val up = GardenClimb(ladder, foot.second, top.second)
        val down = GardenClimb(ladder, top.second, foot.second)
        assertEquals(up.long, down.long)
        val all = (0..down.long).map(down::at)
        assertEquals(155, all.first().y)
        assertTrue(all.zipWithNext().all { (a, b) -> b.y - a.y in 0..1 })
        assertTrue(all.dropLast(1).all { it.clip == BuddyClips.WALK && it.ladder == ladder && it.x == 921 })
        all.last().let { assertEquals(foot, it.x to it.y); assertNull(it.ladder); assertEquals(BuddyClips.NOW, it.clip) }
        // The same rungs, whichever way it goes.
        fun rungs(climb: GardenClimb) = (0..climb.long step GardenHandover.PULL_MS).map { climb.at(it).y }.toSet()
        assertEquals(rungs(up), rungs(down))
    }

    @Test
    fun `from between two rungs it goes on to the next one`() {
        val on = GardenClimb(ladder, 200, top.second)
        // 26 rows over the grass: a rung is at 27, and the top is at 71.
        assertEquals(6 * GardenHandover.PULL_MS, on.long)
        assertEquals(listOf(200, 199, 190), listOf(0, 1, 2).map { on.at(it * GardenHandover.PULL_MS).y })
        val back = GardenClimb(ladder, 200, foot.second)
        assertEquals(listOf(200, 208, 217, 226), (0..3).map { back.at(it * GardenHandover.PULL_MS).y })
        assertEquals(3 * GardenHandover.PULL_MS, back.long)
        // Where it is already there is no way.
        GardenClimb(ladder, 155, 155).let { assertEquals(0, it.long); assertEquals(top, it.at(0).x to it.at(0).y) }
        GardenClimb(ladder, 226, 226).let { assertEquals(0, it.long); assertNull(it.at(0).ladder) }
    }

    @Test
    fun `one that leans it goes up all the same`() {
        val leans = GardenLadder(100 to 226, 118 to 190)
        val all = GardenClimb(leans, 226, 190).let { up -> (0..up.long).map(up::at) }
        assertEquals(100 to 226, all.first().x to all.first().y)
        assertEquals(118 to 190, all.last().x to all.last().y)
        assertTrue(all.zipWithNext().all { (a, b) -> b.x - a.x in 0..1 && a.y - b.y in 0..1 })
    }

    @Test
    fun `one that leads nowhere is none`() {
        assertEquals(ladder, GardenLadder.of(foot, top))
        assertNull(GardenLadder.of(null, top), "it is on the grass")
        assertNull(GardenLadder.of(921 to 155, top))
        assertNull(GardenLadder.of(921 to 100, top), "its foot is over that")
    }

    // ------------------------------------------------------------ in the garden

    private val awake = BuddySheet(key = "a", size = 2, frames = listOf(listOf("..", "..")), clips = mapOf("now" to listOf(listOf(0.0, 500.0)), "walk" to listOf(listOf(0.0, 280.0), listOf(0.0, 280.0)), "petted" to listOf(listOf(0.0, 300.0))))
    private fun buddy(pose: String = "idle", sign: Int? = null) = BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = pose, sign = sign))), sheet = awake)
    private val state = MutableStateFlow(buddy())

    /** Its garden, and that up there. */
    private val home = GardenGround(stand = 286 to 240, across = 124..980, down = 226..252)
    private val lookout = GardenGround(stand = top, across = 124..980, down = 226..252, stops = listOf(921), right = false, ladder = ladder)
    private val there = 853..989
    private var view = there
    private var life: Job? = null

    private fun TestScope.stroll(): GardenStroll = GardenStroll({ currentTime }, { 0.5f }).also { it.looks = { view } }
    private val GardenStroll.spot: GardenSpot get() = at.value!!
    private val GardenSpot.place get() = x to y

    /** From here on it lives in that. */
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

    /** What there was to be seen until that is [done], each place once. */
    private fun TestScope.until(s: GardenStroll, most: Long, what: String, look: (GardenSpot) -> Unit = {}, done: () -> Boolean): List<GardenSpot> {
        val from = currentTime
        val way = mutableListOf(s.spot)
        while (!done()) {
            assertTrue(currentTime - from < most, "$what: not within $most ms, ${s.spot}")
            pass(s, 4) { look(it); if (it != way.last()) way += it }
        }
        return way
    }

    /** One step after the other, or [most] at a time: on the grass, or on the ladder, and nowhere else. */
    private fun List<GardenSpot>.isAWay(most: Int = 1) {
        for ((a, b) in zipWithNext()) assertTrue(abs(a.x - b.x) <= most && abs(a.y - b.y) <= most, "$a to $b")
        for (it in this) if (it.ladder == null) assertTrue(it.y in 226..252, "$it") else assertTrue(it.x == 921 && it.y in 155..226 && it.up == 0, "$it")
    }

    /** It has come up there before their eyes. */
    private fun TestScope.up(s: GardenStroll) {
        s.put(lookout)
        lives(s, lookout)
        pass(s, 400)
        assertEquals(top, s.spot.place)
    }

    @Test
    fun `whoever comes in finds it up there and it stays`() = runTest {
        val s = stroll()
        s.put(lookout)
        assertEquals(GardenSpot(921, 155, ladder = ladder), s.spot)
        lives(s, lookout)
        pass(s, 40_000) { assertEquals(top to BuddyClips.NOW, it.place to it.clip) }
        // They look at the other end of the garden: that is where it is all the same.
        view = 200..336
        pass(s, 20_000) { assertEquals(top, it.place) }
        // It looks to the right where that is what the server says.
        lives(s, lookout.copy(right = true))
        pass(s, 400)
        assertTrue(s.spot.mirrored)
    }

    @Test
    fun `whoever sees it begin sees it walk to the foot and climb`() = runTest {
        val s = stroll()
        s.put(home.copy(stand = 870 to 240))
        lives(s, lookout)
        val way = until(s, 12_000, "up there") { s.spot.place == top && s.spot.clip == BuddyClips.NOW }
        way.isAWay()
        val climbs = way.indexOfFirst { it.ladder != null }
        assertEquals(foot, way[climbs - 1].place, "at the foot of it first")
        assertTrue(way.take(climbs).all { it.ladder == null } && way.drop(climbs).all { it.ladder == ladder })
        assertEquals((155..226).toList(), way.drop(climbs).map { it.y }.distinct().sorted(), "straight up")
        assertTrue(way.drop(climbs).zipWithNext().all { (a, b) -> b.y <= a.y })
    }

    @Test
    fun `once that is over it comes down the same way and goes about as on any day`() = runTest {
        val s = stroll()
        up(s)
        lives(s, home)
        val way = until(s, 4_000, "on the grass") { s.spot.ladder == null }
        way.isAWay()
        assertTrue(way.zipWithNext().all { (a, b) -> b.y >= a.y && b.x == 921 })
        assertEquals(foot, s.spot.place)
        view = 218..354
        until(s, 12_000, "where they look") { s.spot.x in view }.isNotEmpty()
        pass(s, 30_000) { assertTrue(it.ladder == null && it.y in 226..252, "$it") }
    }

    @Test
    fun `where they look elsewhere by then it is down at once`() = runTest {
        val s = stroll()
        up(s)
        view = 218..354
        lives(s, home)
        until(s, 300, "nobody has to wait for that") { s.spot.ladder == null }
        until(s, 4_000, "it is with them") { s.spot.x in view }
        // And up there as soon.
        lives(s, lookout)
        until(s, 9_000, "nor for that") { s.spot.place == top }
    }

    @Test
    fun `its bed is on the grass and it goes from one to the other`() = runTest {
        val s = stroll()
        up(s)
        view = 760..1000
        val bed = GardenGround(stand = 780 to 228, across = 124..980, down = 226..252, stops = listOf(780), right = true)
        lives(s, bed)
        until(s, 12_000, "at its bed") { s.spot.place == bed.stand }.isAWay()
        lives(s, lookout)
        until(s, 12_000, "and up again") { s.spot.place == top }.isAWay()
    }

    /** What needs its feet on the grass: how it comes about, whether it has begun, and what puts an end to it. */
    private inner class Need(val what: String, val begins: () -> Unit, val has: () -> Boolean, val over: () -> Unit)

    private fun needs(s: GardenStroll): List<Need> {
        var errand: GardenErrand? = null
        var dressing: GardenDressing? = null
        var party: GardenPartying? = null
        var leaving: GardenLeaving? = null
        var lighting: GardenLighting? = null
        var going: GardenGoing? = null
        s.errand = { errand }
        s.dressing = { dressing }
        s.party = { party }
        s.leaving = { leaving }
        s.lighting = { lighting }
        s.going = { going }
        val from = { s.spot.place != top && s.spot.ladder == null && s.spot.place != foot }
        return listOf(
            Need("something new", { errand = GardenErrand("w1", null, 940 to 238) }, { s.spot.carries != null }) { errand = null },
            Need("its line", { dressing = GardenDressing("hat", 940 to 238) }, from) { dressing = null },
            Need("a party", { party = GardenPartying("grown", 940 to 238, emptyList()) }, { s.feast.value != null }) { party = null },
            Need("a goodbye", { leaving = GardenLeaving(3, 940 to 226, 900 to 219, 890 to 154, town = 940 to 240, pace = 41f) }, { s.goodbye.value != null }) { leaving = null },
            Need("the lanterns", { lighting = GardenLighting(listOf(920, 940), 236) }, { s.lights.value != null }) { lighting = null },
            Need("a trip", { going = GardenGoing(1, 2065) }, { s.spot.pack }) { going = null },
        )
    }

    @Test
    fun `whatever needs its feet on the grass waits until it is down`() = runTest {
        val s = stroll()
        for (n in 0..5) {
            up(s)
            val need = needs(s)[n]
            need.begins()
            val way = until(s, 6_000, need.what) { need.has() }
            way.isAWay()
            assertTrue(way.any { it.ladder != null && it.y in 170..210 }, "${need.what}: they see it come down")
            assertNull(s.spot.ladder, need.what)
            need.over()
        }
    }

    @Test
    fun `what comes to nothing meanwhile has it climb up again from where it is`() = runTest {
        val s = stroll()
        for (n in 0..5) {
            up(s)
            val need = needs(s)[n]
            need.begins()
            until(s, 3_000, need.what) { s.spot.y > 190 }
            need.over()
            val way = until(s, 3_000, "${need.what}: up again") { s.spot.place == top }
            way.isAWay()
            assertTrue(way.all { it.ladder != null && it.y < 205 }, "${need.what}: from where it was")
        }
    }

    @Test
    fun `petted or under a hand it waits where it is on the ladder and goes on`() = runTest {
        val s = stroll()
        s.put(home.copy(stand = 915 to 226))
        lives(s, lookout)
        until(s, 4_000, "half way up") { s.spot.y < 190 }
        state.value = state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, awake))
        pass(s, 400)
        val petted = s.spot.place
        pass(s, 1_500) { assertEquals(petted to ladder, it.place to it.ladder); assertEquals(BuddyClips.NOW, it.clip) }
        state.value = state.value.copy(act = null)
        until(s, 1_000, "it goes on") { s.spot.y < petted.second - 5 }.isAWay()
        s.held = true
        pass(s, 400)
        val held = s.spot.place
        pass(s, 1_500) { assertEquals(held, it.place) }
        s.held = false
        until(s, 3_000, "up there") { s.spot.place == top }.isAWay()
    }

    @Test
    fun `it goes to sleep at the foot of it before their eyes and at its own place where nobody looks`() = runTest {
        val s = stroll()
        up(s)
        state.value = buddy(pose = "asleep")
        lives(s, home)
        val way = until(s, 4_000, "down") { s.spot.ladder == null }
        way.isAWay()
        assertTrue(way.any { it.y in 180..200 }, "it does not sleep up there")
        pass(s, 5_000) { assertEquals(foot to BuddyClips.NOW, it.place to it.clip) }
        view = 400..536
        pass(s, 500)
        assertEquals(home.stand, s.spot.place)
        // They have looked elsewhere as it went to sleep.
        state.value = buddy()
        view = there
        up(s)
        view = 400..536
        state.value = buddy(pose = "asleep")
        lives(s, home)
        pass(s, 500)
        assertEquals(home.stand, s.spot.place)
        // Only a sign is there while it is on a journey, and that stands at its own place.
        view = there
        state.value = buddy()
        up(s)
        state.value = buddy(pose = "away")
        lives(s, home)
        pass(s, 500)
        assertEquals(home.stand, s.spot.place)
    }

    @Test
    fun `with a sign in its hands it comes down and is never back to front`() = runTest {
        val s = stroll()
        up(s)
        state.value = buddy(pose = "waiting", sign = 2)
        lives(s, home)
        pass(s, 6_000) { assertTrue(!it.mirrored, "$it") }
        assertNull(s.spot.ladder)
    }

    @Test
    fun `in a window of another size it goes on from the rung it is on`() = runTest {
        val s = stroll()
        s.put(home.copy(stand = 915 to 226))
        lives(s, lookout)
        until(s, 4_000, "half way up") { s.spot.y < 190 }
        val was = s.spot
        view = 700..989
        lives(s, lookout.copy(across = 200..970))
        assertTrue(abs(s.spot.y - was.y) <= 1 && s.spot.ladder == ladder, "$was, ${s.spot}")
        until(s, 3_000, "up there") { s.spot.place == top }.isAWay()
        // And down.
        lives(s, home)
        until(s, 3_000, "half way down") { s.spot.y > 190 }
        val now = s.spot
        lives(s, home.copy(across = 200..970))
        assertTrue(abs(s.spot.y - now.y) <= 1 && s.spot.ladder == ladder, "$now, ${s.spot}")
        until(s, 3_000, "down there") { s.spot.ladder == null }.isAWay()
    }

    @Test
    fun `where nothing moves it is up there or down at its place at once`() = runTest {
        val s = stroll()
        view = 200..989
        s.put(home)
        s.keepUp(lookout)
        assertEquals(GardenSpot(921, 155, ladder = ladder), s.spot)
        s.keepUp(lookout)
        assertEquals(GardenSpot(921, 155, ladder = ladder), s.spot)
        s.keepUp(home)
        assertEquals(GardenSpot(286, 240), s.spot)
        // From one doing to the next, both of them in view.
        val bed = GardenGround(stand = 780 to 228, across = 124..980, down = 226..252, stops = listOf(780), right = true)
        s.keepUp(bed)
        assertEquals(GardenSpot(780, 228, mirrored = true), s.spot)
        s.keepUp(lookout)
        s.keepUp(bed)
        assertEquals(GardenSpot(780, 228, mirrored = true), s.spot)
        s.keepUp(bed.copy(stand = 850 to 227, stops = listOf(850)))
        assertEquals(GardenSpot(850, 227, mirrored = true), s.spot)
        // It was half way up as they had it stop.
        s.put(home.copy(stand = 915 to 226))
        lives(s, lookout)
        until(s, 4_000, "half way up") { s.spot.y < 190 }
        life?.cancel()
        runCurrent()
        s.keepUp(lookout)
        assertEquals(top, s.spot.place)
    }

    @Test
    fun `whoever looks away for a while finds it where its place is by then`() = runTest {
        val s = stroll()
        s.put(home.copy(stand = 915 to 226))
        lives(s, lookout)
        until(s, 4_000, "half way up") { s.spot.y < 190 }
        val was = s.spot
        life?.cancel()
        runCurrent()
        assertTrue(was.y in 156..225)
        s.keepUp(lookout, pauses = true)
        assertEquals(top to ladder, s.spot.place to s.spot.ladder, "it has come up meanwhile")
        lives(s, lookout)
        pass(s, 2_000) { assertEquals(top, it.place) }
        // In the morning it is not up there any more, and nobody has seen it come down.
        life?.cancel()
        runCurrent()
        s.keepUp(lookout, pauses = true)
        assertEquals(top, s.spot.place)
        view = 200..989
        s.keepUp(home, pauses = true)
        assertEquals(home.stand to null, s.spot.place to s.spot.ladder)
    }

    @Test
    fun `it comes home on the grass and climbs up after that`() = runTest {
        val s = stroll()
        state.value = buddy(pose = "away")
        s.put(home)
        lives(s, home)
        pass(s, 600)
        // Back from its journey it has a look at the stars.
        state.value = buddy()
        lives(s, lookout)
        val way = until(s, 20_000, "up there") { s.spot.place == top }
        assertTrue(way.any { it.pack }, "they see it come")
        way.dropWhile { it.inside || it.x > view.last + 30 }.let { seen -> assertTrue(seen.first().y in 226..252, "${seen.first()}"); seen.isAWay() }
        // Whoever looks at something else sees it come all the same, and then it goes there.
        state.value = buddy(pose = "away")
        lives(s, home)
        pass(s, 600)
        view = 218..354
        state.value = buddy()
        lives(s, lookout)
        until(s, 20_000, "they see it come") { s.spot.pack && s.spot.x in 270..300 }
        until(s, 20_000, "up there") { s.spot.place == top }
    }

    @Test
    fun `home from a trip it comes to them first and then goes to where it has something to do`() = runTest {
        val s = stroll()
        view = 218..354
        var homes = true
        s.homes = { homes }
        s.came = { homes = false }
        s.put(GardenGround(stand = 2010 to 232, across = 1940..2290, down = 226..252, stops = listOf(2010), right = true, away = true))
        lives(s, lookout)
        until(s, 20_000, "they see it come") { s.spot.pack && s.spot.x in 270..300 }
        until(s, 5_000, "it is home") { !homes }
        until(s, 20_000, "up there") { s.spot.place == top }
    }

    // ------------------------------------------------------------ played with

    private fun GardenStroll.ball(to: Int = 880) = begin(state.value) { at, pace -> GardenFetch(940 to 246, GardenThrow(940, 0, to, 44), at, 226..252, pace) }

    @Test
    fun `the ball flies at once and it climbs down before it runs`() = runTest {
        val s = stroll()
        up(s)
        assertTrue(s.plays(state.value))
        assertTrue(s.ball())
        assertEquals(top, s.spot.place, "it looks after that")
        pass(s, 200)
        assertTrue(s.play.value!!.ball!!.x < 935 && s.spot.place == top, "${s.play.value}")
        val way = until(s, 12_000, "it has it", look = { if (it.ladder != null) assertTrue(s.play.value!!.ball!!.up <= 44 && s.play.value!!.ball!!.x <= 940) }) { s.play.value!!.won }
        way.filter { it.clip != BuddyClips.PETTED }.isAWay(most = 2)
        assertTrue(way.any { it.ladder != null && it.y in 180..200 }, "they see it come down")
        // Nobody holds the ball before it is there.
        assertEquals(940 to 0, s.play.value!!.ball!!.let { it.x to it.up }, "it brings it back")
        while (s.play.value != null) pass(s, 100)
        until(s, 12_000, "and it goes up again") { s.spot.place == top }.isAWay()
    }

    @Test
    fun `the bushes come up once it is down`() = runTest {
        val s = stroll()
        up(s)
        val behind = 900 to 238
        assertTrue(s.begin(state.value) { at, _ -> GardenSeek(listOf(behind, 950 to 238), 0, at, 20, 921, 226..252) })
        val way = until(s, 4_000, "down") { s.play.value!!.bushes.isNotEmpty() }
        way.filter { it.clip != BuddyClips.PETTED }.isAWay(most = 2)
        assertNull(s.spot.ladder)
        assertEquals(foot, s.spot.place)
        // Nobody finds it before it hides.
        var found = false
        s.touch { game, ms -> found = (game as GardenSeek).touch(0, ms) }
        assertTrue(!found)
        until(s, 4_000, "it hides") { s.play.value!!.hides }
        s.touch { game, ms -> found = (game as GardenSeek).touch(0, ms) }
        assertTrue(found)
        until(s, 2_000, "there it is") { s.play.value!!.won }
        while (s.play.value != null) pass(s, 100)
        until(s, 12_000, "and up again") { s.spot.place == top }.isAWay()
        // Where they do not look for it any more it comes out by itself, as on the grass.
        s.begin(state.value) { at, _ -> GardenSeek(listOf(behind, 950 to 238), 0, at, 20, 921, 226..252) }
        s.touch { game, ms -> (game as GardenSeek).comesOut(ms) }
        until(s, 12_000, "it is out") { s.play.value == null }
    }

    @Test
    fun `a hand takes it from where it is and it falls to the grass`() = runTest {
        val s = stroll()
        up(s)
        assertTrue(s.begin(state.value) { at, _ -> GardenLift(at, 226..252, 124..980) })
        assertEquals(155, s.spot.let { it.y - it.up }, "from where it was: ${s.spot}")
        assertNull(s.spot.ladder)
        s.touch { game, _ -> (game as GardenLift).by(-40f, 30f) }
        pass(s, 300)
        s.touch { game, ms -> (game as GardenLift).letGo(ms) }
        until(s, 4_000, "it is down") { s.play.value!!.won }
        assertEquals(Triple(881, 226, 0), s.spot.let { Triple(it.x, it.y, it.up) })
    }

    @Test
    fun `a game that begins elsewhere has it come in on the grass`() = runTest {
        val s = stroll()
        up(s)
        view = 218..354
        assertTrue(s.begin(state.value) { at, pace -> GardenFetch(300 to 246, GardenThrow(300, 0, 250, 44), at, 226..252, pace) })
        assertEquals(354 + GardenStroll.BODY to 226, s.spot.place)
        pass(s, 9_000) { assertTrue(it.ladder == null && it.y in 226..252, "$it") }
    }

    @Test
    fun `in the middle of the ladder a game begins there and is over there`() = runTest {
        val s = stroll()
        s.put(home.copy(stand = 915 to 226))
        lives(s, lookout)
        until(s, 4_000, "half way up") { s.spot.y < 190 }
        val was = s.spot
        assertTrue(s.ball())
        assertEquals(was.place, s.spot.place)
        pass(s, 600)
        assertNotNull(s.spot.ladder)
        s.stops()
        pass(s, 40)
        val now = s.spot
        assertTrue(now.ladder != null && now.y < 226, "$now")
        until(s, 4_000, "up again") { s.spot.place == top }.isAWay()
    }
}
