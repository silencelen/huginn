package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenFetch
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenLeaving
import com.silencelen.huginn.ui.GardenLift
import com.silencelen.huginn.ui.GardenPartying
import com.silencelen.huginn.ui.GardenSeek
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What somebody plays with the buddy in its garden: the ball, hide and seek, and their hand that picks it up. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenGameTest {
    private val rows = 226..252
    private val lay = 310 to 248

    private fun GardenGame.all(until: (GardenGame.Moment) -> Boolean = { it.over }): List<GardenGame.Moment> =
        buildList { var ms = 0L; while (true) { val it = at(ms); add(it); if (until(it)) return@buildList; ms += 16; check(ms < 200_000) { "it never ends" } } }
    private fun GardenSpot.high() = y - up

    // ------------------------------------------------------------ the ball

    private fun fetch(to: Int, child: Pair<Int, Int> = 286 to 240, from: Int = lay.first, up: Int = 0, high: Int = 44, pace: Float = 35f) = GardenFetch(lay, GardenThrow(from, up, to, high), GardenSpot(child.first, child.second), rows, pace)

    @Test
    fun `it runs after the ball, brings it back in its mouth and is glad`() {
        val all = fetch(386).all()
        val flies = all.takeWhile { it.ball!!.rolls }
        assertEquals(GardenGame.Ball(310, 248, up = 0, rolls = true), flies.first().ball)
        assertTrue(flies.maxOf { it.ball!!.up } in 42..44, "so high: ${flies.maxOf { it.ball!!.up }}")
        assertTrue(flies.all { it.ball!!.up >= 0 })
        // Off the grass three times: when it is thrown, and twice more.
        assertEquals(3, flies.zipWithNext { a, b -> b.ball!!.up - a.ball!!.up }.filter { it != 0 }.map { it > 0 }.fold(emptyList<Boolean>()) { runs, up -> if (runs.lastOrNull() == up) runs else runs + up }.count { it })
        val rests = all.first { !it.ball!!.rolls }
        assertEquals(386 to 0, rests.ball!!.x to rests.ball!!.up)
        // In its mouth it is before its face, and as high as that.
        val brings = all.filter { it.child.clip == BuddyClips.WALK && !it.ball!!.rolls && it.ball!!.up > 0 }
        assertTrue(brings.size > 60 && brings.all { abs(it.ball!!.x - it.child.x) == GardenFetch.MOUTH && it.ball!!.x < it.child.x == !it.child.mirrored }, "${brings.take(3)}")
        val last = all.last()
        assertEquals(lay, last.ball!!.let { it.x to it.y } , "where it lay")
        assertEquals(0, last.ball!!.up)
        assertEquals(GardenFetch.BESIDE, abs(last.child.x - lay.first))
        val glad = all.filter { it.child.clip == BuddyClips.PETTED }
        assertTrue(glad.size * 16 in 2_700..2_900 && glad.any { it.child.up == 6 } && glad.any { it.hearts != null })
        // Only its gladness is left: it has been played, and the next one can begin.
        assertEquals(all.count { it.won }, glad.size)
        assertTrue(all.dropWhile { !it.won }.all { it.won })
    }

    @Test
    fun `however it is thrown nothing jumps, and all of it is over soon`() {
        for (child in listOf(286 to 240, 190 to 226, 400 to 252, 310 to 246, 700 to 230)) for (to in listOf(200, 296, 324, 386, 420)) for (pace in listOf(35f, 52f)) for ((up, high) in listOf(0 to 44, 30 to 14, 12 to 70)) {
            val what = "$child, to $to, pace $pace, $up up"
            val all = fetch(to, child, from = 306, up = up, high = high, pace = pace).all()
            assertTrue(all.size * 16 < 16_000, "$what: ${all.size * 16} ms")
            assertEquals(child, all.first().child.let { it.x to it.y }, what)
            assertEquals(306 to up, all.first().ball!!.let { it.x to it.up }, what)
            for ((a, b) in all.zipWithNext()) {
                assertTrue(abs(a.child.x - b.child.x) <= 6 && abs(a.child.high() - b.child.high()) <= 4, "$what: ${a.child} ${b.child}")
                // It is thrown, and taken up from the grass into its mouth.
                assertTrue(abs(a.ball!!.x - b.ball!!.x) <= 26 && abs(a.ball!!.up - b.ball!!.up) <= 12, "$what: ${a.ball} ${b.ball}")
            }
            assertTrue(all.all { it.child.y in rows && it.ball!!.up >= 0 && it.ball!!.y == lay.second }, what)
            assertEquals(lay.first, all.last().ball!!.x, what)
        }
    }

    // ------------------------------------------------------------ hide and seek

    private val bushes = listOf(204 to 244, 249 to 247, 294 to 244)
    private fun seek(behind: Int = 1, child: Pair<Int, Int> = 286 to 240) = GardenSeek(bushes, behind, GardenSpot(child.first, child.second), high = 28, towards = 249, rows = rows)

    @Test
    fun `bushes come up, leaves whirl round it, and it is gone`() {
        val game = seek()
        val all = game.all { it.hides }
        assertEquals(bushes, all.first().bushes.map { it.x to it.y })
        assertTrue(all.first().bushes.all { it.grown == 0f } && all.last().bushes.all { it.grown == 1f })
        assertTrue(all.all { it.child.x == 286 && it.child.y == 240 || it.hides }, "until then it is where it was")
        assertTrue(all.any { it.whirl != null && !it.child.inside } && all.any { it.whirl != null && it.child.inside }, "in the middle of the leaves it goes")
        assertEquals(GardenSeek.HIDDEN_MS / 16, all.size - 1L)
        val gone = all.last()
        assertEquals(249, gone.child.x)
        // The top of its head is under that of the bush.
        assertTrue(gone.child.y - 28 > 247 - 28 && gone.under!! > gone.child.y - 28, "$gone")
        // None of them says which it is.
        assertTrue(game.at(GardenSeek.HIDDEN_MS - 200).bushes.map { it.shaken }.distinct().size == 1)
        // Before that nobody finds anything.
        assertFalse(seek().run { at(500); touch(1, 500) })
    }

    @Test
    fun `it looks out now and then, and laughs at whoever looks behind a wrong one`() {
        val game = seek()
        val top = { ms: Long -> game.at(ms).child.let { it.y - it.up } }
        val down = top(GardenSeek.HIDDEN_MS + 100)
        val peeks = (0..20_000L step 16).map { it to down - top(GardenSeek.HIDDEN_MS + it) }.filter { it.second > 0 }
        assertTrue(peeks.maxOf { it.second } == GardenSeek.PEEKS && peeks.first().first in 2_600..2_640)
        val ms = GardenSeek.HIDDEN_MS + 4_000
        assertEquals(down, top(ms + 1_000))
        assertFalse(game.touch(0, ms))
        assertEquals(listOf(true, false, false), game.at(ms + 100).bushes.map { it.shaken != null })
        assertNotNull(game.at(ms + 100).bushes[0].leaves)
        assertTrue(down - top(ms + 1_000) > 10, "it cannot help looking out")
        assertTrue(game.at(ms + 1_000).run { hides && !won && !over })
        assertFalse(game.touch(7, ms + 1_100), "there is no such bush")
    }

    @Test
    fun `found, it jumps out for joy, and the bushes go again`() {
        for (behind in bushes.indices) for (early in listOf(0L, 2_900L, 40_000L)) {
            val game = seek(behind)
            val ms = GardenSeek.HIDDEN_MS + early
            game.at(ms)
            assertTrue(game.touch(behind, ms))
            assertFalse(game.touch(behind, ms + 50), "once")
            val after = buildList { var t = ms; while (true) { val it = game.at(t); add(it); if (it.over) break; t += 16 } }
            assertTrue(after.none { it.hides })
            for ((a, b) in after.zipWithNext()) assertTrue(abs(a.child.x - b.child.x) <= 3 && abs(a.child.high() - b.child.high()) <= 4, "$behind, $early: ${a.child} ${b.child}")
            val out = after.first { it.before }
            assertNull(out.under, "all of it is there")
            val won = after.first { it.won }
            assertEquals(BuddyClips.PETTED, won.child.clip)
            assertTrue(won.child.y in rows && abs(won.child.x - bushes[behind].first) == GardenSeek.OUT)
            assertTrue(after.last().bushes.isEmpty() && after.any { it.hearts != null })
            assertTrue(after.size * 16 in 3_300..3_700, "${after.size * 16}")
        }
    }

    @Test
    fun `where nobody looks for it, it comes out by itself, and that is no win`() {
        val all = seek(0).all()
        assertTrue(all.size * 16 in 93_000..97_000, "${all.size * 16}")
        assertTrue(all.none { it.won } && all.none { it.hearts != null } && all.last().before)
    }

    @Test
    fun `where they want to play something else it comes out by itself as soon as it can`() {
        for (ms in listOf(0L, 900L, 1_900L, GardenSeek.HIDDEN_MS + 5_000)) {
            val game = seek(1)
            game.at(ms)
            game.comesOut(ms)
            val after = buildList { var t = ms; while (true) { val it = game.at(t); add(it); if (it.over) break; t += 16 } }
            assertTrue(after.none { it.won || it.hides } && after.last().before, "$ms")
            assertTrue(after.size * 16 <= (GardenSeek.HIDDEN_MS - ms).coerceAtLeast(0) + 3_700, "$ms: ${after.size * 16}")
            assertFalse(game.touch(1, ms + 2_100), "nobody finds it any more")
        }
    }

    @Test
    fun `as many bushes as there is room for`() {
        assertEquals(listOf(2, 2, 3, 4, 4), listOf(60, 128, 190, 260, 2_000).map { GardenSeek.bushes(it, 48) })
    }

    // ------------------------------------------------------------ in somebody's hand

    private fun lift() = GardenLift(GardenSpot(286, 240, mirrored = true), rows, 160..781)

    @Test
    fun `it hangs in a hand, goes where that goes, and stays where it is put`() {
        val it = lift()
        assertEquals(0, it.at(0).child.up)
        val hangs = it.at(400)
        assertTrue(hangs.air && hangs.child.up == GardenLift.HIGH && hangs.child.mirrored)
        it.by(30f, -40f)
        val up = it.at(500).child
        assertEquals(GardenSpot(316, 226, mirrored = true, up = 226 - (200 - 16)), up, "over the grass that is under it")
        it.by(-400f, 200f)
        assertEquals(160 + GardenStroll.BODY to 252, it.under, "no further than all of it is in the garden")
        it.by(2_000f, 0f)
        assertEquals(781 - GardenStroll.BODY to 252, it.under)
        it.over(420f)
        assertEquals(420 to 252, it.under)
        assertTrue(it.at(600).child.up in 1..GardenLift.HIGH, "a hand that goes on down does not press it into the grass")
        it.letGo(700)
        it.by(50f, 0f); it.over(200f); it.letGo(720)
        val all = buildList { var ms = 700L; while (true) { val m = it.at(ms); add(m); if (m.over) break; ms += 16 } }
        assertTrue(all.zipWithNext().all { (a, b) -> a.child.x == 420 && b.child.y == 252 && b.child.up <= a.child.up })
        val lands = all.first { !it.air }
        assertTrue(lands.child.up == 0 && lands.dust == 0L.coerceAtLeast(lands.dust!!) && lands.dust!! < 16)
        assertEquals(BuddyClips.PETTED, all.first { it.won }.child.clip)
        assertTrue(all.size * 16 in 2_400..3_000, "${all.size * 16}")
    }

    @Test
    fun `from higher up it falls longer`() {
        fun falls(dy: Float) = lift().run { by(0f, dy); at(300); letGo(300); (300L..3_000L step 4).first { !at(it).air } - 300 }
        assertTrue(falls(-100f) > falls(-40f) + 80 && falls(-40f) > falls(0f), "${falls(-100f)} ${falls(-40f)} ${falls(0f)}")
        assertTrue(falls(-190f) < 600)
    }

    // ------------------------------------------------------------ out in the garden

    private val sheet = BuddySheet(key = "a", size = 2, frames = listOf(listOf("..", "..")), clips = mapOf("now" to listOf(listOf(0.0, 500.0)), "walk" to listOf(listOf(0.0, 280.0), listOf(0.0, 280.0))))
    private fun buddy(sign: Int? = null, pose: String = "idle") = BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = pose, sign = sign))), sheet = sheet)
    private val state = MutableStateFlow(buddy())
    private val meadow = GardenGround(stand = 286 to 240, across = 160..781, down = rows)
    private var view = 218..354
    private var next: GardenPartying? = null
    private var leaving: GardenLeaving? = null
    private var errand: GardenErrand? = null
    private var listens = false
    private val played = mutableListOf<GardenGame.Kind>()

    private fun TestScope.stroll(test: (GardenStroll) -> Unit) {
        val s = GardenStroll({ currentTime }, { 0.5f })
        s.looks = { view }
        s.party = { next }
        s.partied = { next = null }
        s.leaving = { leaving }
        s.climbed = { leaving = null }
        s.errand = { errand }
        s.delivered = { errand = null }
        s.listens = { listens }
        s.played = { played += it.kind }
        val life = backgroundScope.launch { s.live(state, meadow) }
        runCurrent()
        test(s)
        life.cancel()
    }
    private fun TestScope.pass(ms: Long, look: () -> Unit = {}) { val end = currentTime + ms; while (currentTime < end) { advanceTimeBy(16); runCurrent(); look() } }
    private fun GardenStroll.throws(to: Int = 340) = begin(state.value) { at, pace -> GardenFetch(lay, GardenThrow(lay.first, 0, to, 44), at, rows, pace) }

    @Test
    fun `it plays, the server hears of that once, and then it lives on`() = runTest {
        stroll { s ->
            pass(1_000)
            assertTrue(s.plays(state.value) && s.play.value == null)
            assertTrue(s.throws())
            assertNotNull(s.play.value, "at once")
            assertEquals(GardenGame.Kind.BALL, s.game)
            assertFalse(s.plays(state.value) || s.throws(), "one at a time")
            var told = 0L
            var ends = 0L
            pass(16_000) {
                if (played.isNotEmpty() && told == 0L) told = currentTime
                if (s.play.value != null) { ends = currentTime; assertEquals(s.play.value!!.child, s.at.value) }
            }
            assertEquals(listOf(GardenGame.Kind.BALL), played)
            assertTrue(told in ends - 3_000..ends - 2_600, "as soon as it has it: $told $ends")
            assertNull(s.play.value)
            assertEquals(0, s.at.value!!.up)
            pass(60_000)
            assertEquals(1, played.size)
        }
    }

    @Test
    fun `glad about the one it begins the next, and that one is not ended by the first`() = runTest {
        stroll { s ->
            pass(500)
            s.throws()
            while (played.isEmpty()) pass(16)
            assertTrue(s.plays(state.value) && s.game == null)
            assertTrue(s.throws(to = 280))
            pass(3_500) { assertNotNull(s.play.value) }
            while (s.play.value != null) pass(16)
            assertEquals(2, played.size)
        }
    }

    @Test
    fun `another size of the window does not end a game, and whoever looks away does`() = runTest {
        val s = GardenStroll({ currentTime }, { 0.5f })
        s.looks = { view }; s.played = { played += it.kind }
        var life = backgroundScope.launch { s.live(state, meadow) }
        pass(500)
        s.throws()
        pass(1_500)
        val was = s.play.value!!
        life.cancel()
        view = 240..330
        life = backgroundScope.launch { s.live(state, meadow) }
        runCurrent()
        assertNotNull(s.play.value)
        assertTrue(abs(s.at.value!!.x - was.child.x) <= 6, "it goes on where it was")
        while (played.isEmpty()) pass(16)
        while (s.play.value != null) pass(16)
        s.throws()
        pass(1_500)
        life.cancel()
        // Nothing moves any more: the ball is where it lay, and it stands on the grass.
        s.keepUp(meadow)
        assertNull(s.play.value)
        assertTrue(s.at.value!!.run { up == 0 && x in view })
        assertTrue(s.plays(state.value))
        assertEquals(1, played.size)
    }

    @Test
    fun `it plays only while it is free for that, and what waits begins after it`() = runTest {
        stroll { s ->
            pass(500)
            for (pose in listOf("asleep", "away")) { state.value = buddy(pose = pose); assertFalse(s.throws(), pose) }
            state.value = buddy(sign = 2)
            assertTrue(s.throws(), "with something to say to them it plays all the same")
            pass(12_000) { assertFalse(s.at.value!!.mirrored, "its sign can be read") }
            state.value = buddy()
            next = GardenPartying("grown", 258 to 238, emptyList())
            pass(1_000)
            assertNotNull(s.feast.value)
            assertFalse(s.throws(), "it has its party")
            while (s.feast.value != null) pass(16)
            assertTrue(s.throws())
            next = GardenPartying("elder", 258 to 238, emptyList())
            errand = GardenErrand("w1", "library", 396 to 215)
            while (s.play.value != null) { assertNull(s.feast.value); assertNull(s.at.value!!.carries); pass(16) }
            pass(1_000)
            assertNotNull(s.feast.value)
        }
    }

    @Test
    fun `whoever has gone far along finds it at the edge of what they see`() = runTest {
        stroll { s ->
            pass(500)
            view = 500..636
            assertTrue(s.begin(state.value) { at, _ -> GardenLift(at, rows, 160..781) })
            assertEquals(500 - GardenStroll.BODY, s.at.value!!.x)
            s.touch { game, ms -> (game as GardenLift).by(80f, 0f) }
            assertEquals(500 - GardenStroll.BODY + 80, s.at.value!!.x, "at once, and not with the next frame")
            pass(400)
            assertTrue(s.at.value!!.up == GardenLift.HIGH && s.play.value!!.air)
            s.touch { game, ms -> (game as GardenLift).letGo(ms) }
            pass(700)
            assertEquals(0, s.at.value!!.up)
            pass(3_000)
            assertEquals(listOf(GardenGame.Kind.LIFT), played)
        }
    }

    @Test
    fun `it stands where it is for as long as it listens to somebody`() = runTest {
        listens = true
        stroll { s ->
            val was = s.at.value
            leaving = GardenLeaving(3, 318 to 226, 232 to 219, 206 to 154, town = 356 to 240, pace = 41f)
            errand = GardenErrand("w1", "library", 396 to 215)
            pass(20_000) { assertEquals(was, s.at.value) }
            listens = false
            pass(500)
            assertNotNull(s.goodbye.value)
        }
    }
}
