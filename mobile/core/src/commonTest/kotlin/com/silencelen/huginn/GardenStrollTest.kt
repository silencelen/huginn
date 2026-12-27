package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenDressing
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStroll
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
import kotlin.test.assertTrue

/** The buddy that comes along with whoever walks through the garden, and takes home what is new. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenStrollTest {
    private val awake = BuddySheet(key = "a", size = 2, frames = listOf(listOf("..", "..")), clips = mapOf("now" to listOf(listOf(0.0, 500.0)), "walk" to listOf(listOf(0.0, 280.0), listOf(0.0, 280.0))))
    private val state = MutableStateFlow(BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle"))), sheet = awake))
    private val meadow = GardenGround(stand = 286 to 240, across = 160..781, down = 226..252)
    private val room = GardenGround(stand = 72 to 223, across = 0..1007, down = 223..223, stops = List(7) { it * 144 + 72 })
    private var view = 218..354
    private var luck = 0.5f
    private var errand: GardenErrand? = null
    private val delivered = mutableListOf<GardenErrand>()
    private val pears = GardenErrand("w1", "art-museum", 482 to 215)

    private fun TestScope.stroll(ground: GardenGround, test: (GardenStroll) -> Unit) {
        val s = GardenStroll({ currentTime }, { luck })
        s.looks = { view }
        s.errand = { errand }
        s.delivered = { delivered += it; errand = null }
        val life = backgroundScope.launch { s.live(state, ground) }
        runCurrent()
        test(s)
        life.cancel()
    }

    /** Lets [ms] pass, and looks at every place it is in meanwhile. */
    private fun TestScope.pass(s: GardenStroll, ms: Long, look: (GardenSpot) -> Unit = {}) {
        val end = currentTime + ms
        while (currentTime < end) { advanceTimeBy(16); runCurrent(); look(s.at.value!!) }
    }

    @Test
    fun `it is where it lives when somebody comes, and potters about there`() = runTest {
        stroll(meadow) { s ->
            assertEquals(GardenSpot(286, 240), s.at.value)
            pass(s, 4_900) { assertEquals(GardenSpot(286, 240), it) }
            luck = 0.9f
            val seen = mutableSetOf<GardenSpot>()
            pass(s, 60_000) { seen += it }
            assertTrue(seen.size > 20, "it does not only stand there: $seen")
            assertTrue(seen.all { it.y in 226..252 && it.x in 218..354 }, "in sight and on the grass: $seen")
            assertTrue(seen.any { it.clip == BuddyClips.NOW } && seen.any { it.clip == BuddyClips.WALK })
        }
    }

    /** Somebody goes along with it, as the view does: it is in the middle of that. */
    private fun follow(at: GardenSpot) { view = at.x - 68..at.x + 68 }

    @Test
    fun `something new is held up, taken in at its door, and left there`() = runTest {
        errand = pears
        stroll(meadow) { s ->
            assertEquals(GardenSpot(286, 240, carries = "w1"), s.at.value)
            pass(s, 850) { assertEquals(286 to 240, it.x to it.y, "whoever is there sees it first") }
            val way = mutableListOf(s.at.value!!)
            while (!s.at.value!!.inside) pass(s, 16) { if (it != way.last()) way += it; follow(it) }
            assertTrue(currentTime in 5_000..11_500, "it does not run, and nobody waits for ever: $currentTime")
            val out = way.dropLast(1)
            assertTrue(out.zipWithNext().all { (a, b) -> abs(a.x - b.x) <= 1 && abs(a.y - b.y) <= 1 }, "one step after the other")
            assertTrue(out.all { it.carries == "w1" && !it.inside } && way.last().carries == null)
            assertTrue(out.drop(1).all { it.clip == BuddyClips.WALK || it.x == 482 }, "on its feet")
            assertEquals(482 to 216, out.last().x to out.last().y, "right before the door")
            // In there it takes a moment. Then the flag can go up, and it comes out when that has.
            assertEquals(emptyList(), delivered)
            pass(s, 750)
            assertEquals(listOf(pears), delivered)
            assertTrue(s.at.value!!.inside)
            pass(s, 1_050)
            assertFalse(s.at.value!!.inside)
            pass(s, 3_000) { assertTrue(!it.inside && it.carries == null) }
            assertEquals(508 to 239, s.at.value!!.x to s.at.value!!.y, "a few steps from it")
            assertEquals(listOf(pears), delivered, "once")
        }
    }

    @Test
    fun `from when it takes that up until it has gone aside from there it says so`() = runTest {
        stroll(meadow) { s ->
            pass(s, 1_000) { assertFalse(s.takes.value) }
            errand = pears
            while (s.at.value!!.carries == null) pass(s, 16)
            while (s.takes.value) pass(s, 16) { assertTrue(s.takes.value || !it.inside && it.carries == null); follow(it) }
            assertEquals(listOf(pears), delivered)
            assertEquals(508 to 239, s.at.value!!.x to s.at.value!!.y, "a few steps from it")
            pass(s, 3_000) { assertFalse(s.takes.value) }
            // Something else has come between, or it is not to be taken there any more.
            errand = GardenErrand("lantern", null, 330 to 234)
            pass(s, 2_000) { follow(it) }
            assertTrue(s.takes.value && s.at.value!!.carries == "lantern")
            errand = null
            pass(s, 100)
            assertFalse(s.takes.value || s.at.value!!.carries != null)
        }
        // In at its window it takes nothing anywhere.
        stroll(GardenGround(stand = 482 to 215, across = 160..781, down = 226..252, stops = listOf(482), door = true)) { s ->
            assertTrue(s.at.value!!.inside)
            pass(s, 1_000) { assertFalse(s.takes.value) }
        }
    }

    @Test
    fun `the last house is not further away for that, and what nobody sees takes no time`() = runTest {
        errand = GardenErrand("w2", "travel-museum", 748 to 215)
        stroll(meadow) { s ->
            while (!s.at.value!!.inside) pass(s, 16) { follow(it) }
            assertTrue(currentTime < 12_000, "$currentTime")
        }
        delivered.clear()
        // They are somewhere else, and stay there: it leaves at their edge and is at the door.
        errand = GardenErrand("w2", "travel-museum", 748 to 215)
        view = 218..354
        stroll(meadow) { s ->
            val before = currentTime
            val seen = mutableListOf<Int>()
            while (!s.at.value!!.inside) pass(s, 16) { seen += it.x }
            assertTrue(currentTime - before < 5_000, "${currentTime - before}")
            assertTrue(seen.filter { it <= 354 }.zipWithNext().all { (a, b) -> b - a in 0..1 }, "as long as they see it, it walks")
        }
        // They go on to the houses while it is on its way: it comes in at their edge.
        errand = GardenErrand("w3", "library", 396 to 215)
        view = 218..354
        stroll(meadow) { s ->
            pass(s, 1_000)
            assertTrue(s.at.value!!.x in 286..300)
            view = 340..476
            pass(s, 200)
            assertTrue(s.at.value!!.x in 340 - GardenStroll.BODY..340, "${s.at.value}")
            pass(s, 6_000)
            assertEquals("library", delivered.single().house)
        }
    }

    @Test
    fun `what it has found it puts down in the open, and goes aside to look at it`() = runTest {
        val lantern = GardenErrand("lantern", null, 330 to 234)
        errand = lantern
        stroll(meadow) { s ->
            assertEquals("lantern", s.at.value!!.carries)
            val way = mutableListOf(s.at.value!!)
            while (delivered.isEmpty()) pass(s, 16) { if (it != way.last()) way += it; follow(it) }
            // It is put down in the moment it is gone from its head, and it goes in nowhere.
            assertEquals(listOf(lantern), delivered)
            assertTrue(way.dropLast(1).all { it.carries == "lantern" } && way.none { it.inside }, "$way")
            assertEquals(GardenSpot(330, 235, mirrored = true), s.at.value!!.copy(clip = BuddyClips.NOW), "right before it, so that it is behind it")
            assertTrue(way.zipWithNext().all { (a, b) -> abs(a.x - b.x) <= 1 && abs(a.y - b.y) <= 1 }, "one step after the other")
            pass(s, 900) { assertEquals(330 to 235, it.x to it.y, "a moment") }
            pass(s, 4_000) { assertTrue(it.carries == null) }
            assertEquals(GardenSpot(366, 239), s.at.value, "beside it, with its head to it")
        }
    }

    private val bow = GardenDressing("bow", 250 to 238)

    @Test
    fun `it comes to its line and hops into what they have chosen there, and stands in that for them to see`() = runTest {
        stroll(meadow) { s ->
            val put = mutableListOf<GardenDressing>()
            var wish: GardenDressing? = null
            s.dressing = { wish }
            s.dresses = { put += it; wish = null }
            pass(s, 500)
            wish = bow
            val since = currentTime
            val way = mutableListOf(s.at.value!!)
            while (put.isEmpty()) pass(s, 16) { if (it != way.last()) way += it }
            assertEquals(listOf(bow), put, "once it is there")
            assertEquals(250 to 238, s.at.value!!.x to s.at.value!!.y)
            assertTrue(way.zipWithNext().all { (a, b) -> abs(a.x - b.x) <= 1 && abs(a.y - b.y) <= 1 }, "on foot: $way")
            assertTrue(currentTime - since < 3_500, "they wait for it: ${currentTime - since}")
            val hops = mutableListOf<GardenSpot>()
            pass(s, 900) { hops += it }
            assertTrue(hops.any { it.up > 5 && it.clip == BuddyClips.PETTED } && hops.all { it.x == 250 }, "$hops")
            pass(s, 200)
            assertEquals(GardenSpot(250, 238), s.at.value, "on the ground again, and to be looked at")
            luck = 0.95f
            pass(s, 2_000) { assertEquals(250, it.x) }
            assertEquals(listOf(bow), put, "that once")
        }
    }

    @Test
    fun `where all of its ground is out of view there it stays in what it has put on, for as long as they look`() = runTest {
        // A phone at the left end of the garden: the grass it walks on begins further right.
        view = 20..150
        stroll(meadow) { s ->
            var wish: GardenDressing? = GardenDressing("bow", 66 to 238)
            s.dressing = { wish }
            s.dresses = { wish = null }
            while (wish != null) pass(s, 16)
            pass(s, 40_000) { assertEquals(66, it.x, "$it") }
            // They have gone on, and it is where they are.
            view = 218..354
            pass(s, 9_000)
            assertTrue(s.at.value!!.x in 218..354, "${s.at.value}")
            view = 20..150
            pass(s, 9_000)
            assertTrue(s.at.value!!.x != 66, "that is over")
        }
    }

    @Test
    fun `where the first of its grass is at the edge of what they see it is all in view as well`() = runTest {
        val grass = GardenGround(stand = 286 to 240, across = 124..781, down = 226..252)
        for (columns in listOf(130, 142, 144, 149, 154, 160, 170, 200)) for (by in listOf(0.1f, 0.5f, 0.9f)) {
            view = 0 until columns
            luck = by
            stroll(grass) { s ->
                var wish: GardenDressing? = GardenDressing("bow", 66 to 238)
                s.dressing = { wish }
                s.dresses = { wish = null }
                while (wish != null) pass(s, 16)
                pass(s, 12_000)
                val x = s.at.value!!.x
                assertTrue(x - GardenStroll.BODY in view && x + GardenStroll.BODY in view, "of $columns columns it is at $x")
            }
        }
    }

    @Test
    fun `from far away it is at its line as soon, and with another wish on the way it is that`() = runTest {
        stroll(meadow) { s ->
            val put = mutableListOf<GardenDressing>()
            var wish: GardenDressing? = null
            s.dressing = { wish }
            s.dresses = { put += it; wish = null }
            view = 640..776
            pass(s, 9_000)
            assertTrue(s.at.value!!.x > 600)
            // They have gone back to its line by themselves, and it was somewhere else.
            view = 200..336
            wish = bow
            var since = currentTime
            while (put.isEmpty()) pass(s, 16)
            assertTrue(currentTime - since < 3_500, "${currentTime - since}")
            pass(s, 6_000)
            // With all of it in view it hurries.
            view = 160..781
            luck = 0.99f
            pass(s, 60_000)
            put.clear()
            wish = GardenDressing("hat", if (s.at.value!!.x > 470) 180 to 238 else 760 to 238)
            since = currentTime
            pass(s, 700)
            val hat = wish
            wish = GardenDressing(null, wish!!.at)
            while (put.isEmpty()) pass(s, 16)
            assertTrue(currentTime - since < 4_500, "${currentTime - since}")
            assertEquals(null, put.single().piece, "not $hat any more")
        }
    }

    @Test
    fun `while somebody pets it on its way to its line that is what it does`() = runTest {
        stroll(meadow) { s ->
            val put = mutableListOf<GardenDressing>()
            s.dressing = { bow.takeIf { put.isEmpty() } }
            s.dresses = { put += it }
            pass(s, 600)
            val petted = s.at.value!!
            assertTrue(petted.x < 286)
            state.value = state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, awake))
            pass(s, 2_000) { assertTrue(abs(it.x - petted.x) <= 1, "$it") }
            assertTrue(put.isEmpty())
            state.value = state.value.copy(act = null)
            pass(s, 3_500)
            assertEquals(listOf(bow), put)
        }
    }

    @Test
    fun `at the edge of the garden there is room beside it as well`() = runTest {
        for (x in listOf(172, 775)) {
            delivered.clear()
            errand = GardenErrand("gnome", null, x to 226)
            stroll(meadow) { s ->
                while (delivered.isEmpty()) pass(s, 16) { follow(it) }
                pass(s, 6_000) { follow(it); assertTrue(it.x in 160..781 && it.y in 226..252, "$it") }
            }
        }
    }

    @Test
    fun `busy at the place it likes best it stays there, and goes back to it when they look there again`() = runTest {
        stroll(meadow) { s ->
            s.sits = { true }
            luck = 0.95f
            pass(s, 60_000) { assertEquals(GardenSpot(286, 240), it) }
            view = 640..776
            pass(s, 8_000)
            assertTrue(s.at.value!!.x in 640..776, "it goes along with them all the same: ${s.at.value}")
            view = 218..354
            pass(s, 9_000)
            assertEquals(286 to 240, s.at.value!!.x to s.at.value!!.y)
        }
    }

    @Test
    fun `up at night it goes for a walk with its light`() = runTest {
        // So far it goes at once, and so long it stands between two ways.
        fun ways(walks: Boolean): Pair<Int, Int> {
            var far = 0; var ways = 0
            stroll(meadow) { s ->
                s.walks = { walks }
                var from = s.at.value!!.x
                var goes = false
                repeat(40) {
                    luck = listOf(0.04f, 0.93f, 0.5f, 0.71f, 0.22f)[it % 5]
                    pass(s, 3_000) { now ->
                        val on = now.clip == BuddyClips.WALK
                        if (on && !goes) from = now.x
                        if (!on && goes) { ways++; far = maxOf(far, abs(now.x - from)) }
                        goes = on
                        assertTrue(now.x in view, "where they look")
                    }
                }
            }
            return far to ways
        }
        val (far, often) = ways(walks = false)
        val (further, more) = ways(walks = true)
        assertTrue(further > far * 3 / 2, "$further, and $far otherwise")
        assertTrue(more > often * 3 / 2, "$more ways, and $often otherwise")
    }

    @Test
    fun `it can be petted on its way, and goes on after that`() = runTest {
        errand = pears
        stroll(meadow) { s ->
            pass(s, 2_500) { follow(it) }
            val here = s.at.value!!.x
            assertTrue(here in 290..470)
            state.value = state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, awake))
            pass(s, 3_000)
            assertEquals(GardenSpot(here, s.at.value!!.y, mirrored = true, carries = "w1"), s.at.value, "it holds on to it")
            state.value = state.value.copy(act = null)
            while (!s.at.value!!.inside) pass(s, 16) { follow(it) }
        }
    }

    @Test
    fun `under somebody's hand it stands still, wherever it was going, and goes on after that`() = runTest {
        errand = pears
        stroll(meadow) { s ->
            pass(s, 2_500)
            val here = s.at.value!!.x
            assertTrue(here in 290..470)
            s.held = true
            pass(s, 3_000) { assertEquals(here to "w1", it.x to it.carries) }
            assertEquals(BuddyClips.NOW, s.at.value!!.clip)
            s.held = false
            while (!s.at.value!!.inside) pass(s, 16)
            while (s.at.value!!.inside) pass(s, 16)
            // Nor does it go on along with them.
            view = 580..716
            pass(s, 1_500)
            val there = s.at.value!!.x
            assertTrue(there in 484..640, "$there")
            s.held = true
            pass(s, 3_000) { assertEquals(there, it.x) }
            s.held = false
            pass(s, 6_000)
            assertTrue(s.at.value!!.x > there + 20, "${s.at.value}")
        }
    }

    @Test
    fun `night falls, or another client has brought it there`() = runTest {
        errand = pears
        val day = state.value
        val night = day.copy(view = day.view!!.copy(buddy = day.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))
        stroll(meadow) { s ->
            pass(s, 2_500) { follow(it) }
            state.value = night
            pass(s, 400) { }
            assertTrue(s.at.value!!.carries == null && s.at.value!!.clip == BuddyClips.NOW, "${s.at.value}")
            assertEquals(emptyList(), delivered)
            state.value = day
            pass(s, 400) { }
            assertEquals("w1", s.at.value!!.carries, "in the morning it sets off again")
            pass(s, 1_500) { follow(it) }
            errand = null
            pass(s, 100)
            assertTrue(s.at.value!!.carries == null && !s.at.value!!.inside)
            pass(s, 10_000)
            assertEquals(emptyList(), delivered)
        }
    }

    @Test
    fun `whoever leaves while it is in the house finds it outside`() = runTest {
        errand = pears
        view = 414..550
        val s = GardenStroll({ currentTime }, { luck })
        s.looks = { view }
        s.errand = { errand }
        s.delivered = { delivered += it; errand = null }
        for (left in listOf(true, false)) {
            val life = backgroundScope.launch { s.live(state, meadow) }
            while (s.at.value?.inside != true) pass(s, 16)
            life.cancel()
            assertTrue(s.at.value!!.inside)
            if (left) s.keepUp(meadow) else backgroundScope.launch { s.live(state, meadow) }
            runCurrent()
            assertFalse(s.at.value!!.inside)
        }
    }

    @Test
    fun `it goes where they go, one step after the other, with its head in front`() = runTest {
        stroll(meadow) { s ->
            view = 300..436
            var last = s.at.value!!
            pass(s, 9_000) { now ->
                assertTrue(abs(now.x - last.x) <= 1 && abs(now.y - last.y) <= 1, "$last to $now")
                if (now.x > last.x) assertTrue(now.mirrored && now.clip == BuddyClips.WALK, "its pictures head to the left: $now")
                if (now.x < last.x) assertTrue(!now.mirrored && now.clip == BuddyClips.WALK, "$now")
                last = now
            }
            assertTrue(abs(last.x - 368) <= 30, "it is with them: $last")
            // And back. They go on while it is on its way.
            for (x in 299 downTo 240) { view = x..x + 136; pass(s, 40) }
            pass(s, 8_000)
            assertTrue(abs(s.at.value!!.x - 308) <= 45, "${s.at.value}")
        }
    }

    @Test
    fun `whoever is far away is not waited for`() = runTest {
        stroll(meadow) { s ->
            // From the tree to the last of the houses, in one go.
            view = 640..776
            var seen = 0
            pass(s, 6_500) { if (it.x in view) seen++ }
            assertTrue(seen > 0 && abs(s.at.value!!.x - 708) <= 45, "it is there in time: ${s.at.value}")
            assertTrue(s.at.value!!.x <= 781 - GardenStroll.BODY)
        }
    }

    @Test
    fun `nobody sees it jump`() = runTest {
        stroll(meadow) { s ->
            var last = s.at.value!!
            for (from in listOf(640, 160, 400, 200)) {
                view = from..from + 136
                pass(s, 7_000) { now ->
                    if (abs(now.x - last.x) > 1) assertTrue(last.x < view.first - 16 || last.x > view.last + 16, "at $last, with $view in view")
                    if (abs(now.x - last.x) > 1) assertTrue(now.x < view.first - 14 || now.x > view.last + 14, "to $now, with $view in view")
                    last = now
                }
            }
        }
    }

    @Test
    fun `it stands still for a hand, and asleep it stays where it lies until nobody sees it`() = runTest {
        stroll(meadow) { s ->
            view = 400..536
            pass(s, 500)
            val here = s.at.value!!
            state.value = state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, awake), acts = 1)
            pass(s, 3_000)
            assertTrue(abs(s.at.value!!.x - here.x) <= 1)
            assertEquals(BuddyClips.NOW, s.at.value!!.clip)
            state.value = state.value.copy(act = null)
            pass(s, 2_000)
            val on = s.at.value!!
            assertTrue(on.x > here.x + 10)
            // Its picture has steps by night as well.
            state.value = inPose("asleep")
            pass(s, 20_000)
            assertTrue(abs(s.at.value!!.x - on.x) <= 1)
            assertEquals(BuddyClips.NOW, s.at.value!!.clip)
            // From then on it is where it lives, for whoever comes by there.
            view = 600..736
            pass(s, 300)
            assertEquals(GardenSpot(286, 240), s.at.value)
            state.value = inPose("idle")
            pass(s, 8_000)
            assertTrue(s.at.value!!.x in view, "in the morning it comes along: ${s.at.value}")
        }
    }

    @Test
    fun `out of its egg it looks round first`() = runTest {
        val s = GardenStroll({ currentTime }, { luck })
        s.looks = { 500..636 }
        s.hatched(348 to 224)
        val life = backgroundScope.launch { s.live(state, meadow) }
        runCurrent()
        pass(s, 1_400) { assertEquals(GardenSpot(348, 224), it) }
        pass(s, 5_000)
        assertTrue(s.at.value!!.x in 500..636, "${s.at.value}")
        life.cancel()
    }

    private fun inPose(pose: String) = state.value.let { it.copy(view = it.view!!.copy(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = pose)))) }

    @Test
    fun `whoever comes by night finds it where it lives, and not where they look`() = runTest {
        state.value = inPose("asleep")
        view = 500..636
        stroll(meadow) { s ->
            assertEquals(GardenSpot(286, 240), s.at.value)
            pass(s, 5_000) { assertEquals(GardenSpot(286, 240), it) }
        }
        // The same where nothing moves.
        val s = GardenStroll({ 0L }).apply { looks = { view } }
        s.keepUp(meadow, stays = true)
        assertEquals(GardenSpot(286, 240), s.at.value)
        view = 600..736
        s.keepUp(meadow, stays = true)
        assertEquals(GardenSpot(286, 240), s.at.value)
        // Night has fallen while it was out with somebody.
        s.keepUp(meadow)
        assertEquals(668, s.at.value!!.x)
        s.keepUp(meadow, stays = true)
        assertEquals(668, s.at.value!!.x)
        view = 400..536
        s.keepUp(meadow, stays = true)
        assertEquals(GardenSpot(286, 240), s.at.value)
    }

    @Test
    fun `with its sign up it is not turned round`() = runTest {
        state.value = state.value.let { it.copy(view = it.view!!.copy(buddy = Buddy(name = "Skaii", mood = BuddyMood(sign = 2)))) }
        stroll(meadow) { s ->
            view = 500..636
            pass(s, 6_000) { assertFalse(it.mirrored, "the number on it would be back to front") }
        }
    }

    @Test
    fun `in a room it goes from one rug to the next, and waits there`() = runTest {
        view = 0..136
        stroll(room) { s ->
            assertEquals(GardenSpot(72, 223), s.at.value)
            pass(s, 20_000) { assertEquals(GardenSpot(72, 223), it) }
            view = 130..266
            pass(s, 8_000)
            assertEquals(216 to 223, s.at.value!!.let { it.x to it.y })
        }
        // The door opens where the newest work is.
        view = 500..636
        stroll(room) { s -> assertEquals(504, s.at.value!!.x) }
    }

    @Test
    fun `it goes to and fro on its rug while there is music, and stands in the middle of it again after that`() = runTest {
        view = 0..136
        var music = false
        stroll(room) { s ->
            s.music = { music }
            pass(s, 1_000) { assertEquals(GardenSpot(72, 223), it) }
            music = true
            val seen = mutableListOf<GardenSpot>()
            pass(s, 20_000) { seen += it }
            assertEquals(46 to 98, seen.minOf { it.x } to seen.maxOf { it.x })
            assertEquals(setOf(223), seen.map { it.y }.toSet())
            // Heading right it is turned round.
            for ((a, b) in seen.zipWithNext()) if (a.x != b.x) assertEquals(b.x > a.x, b.mirrored)
            music = false
            pass(s, 8_000)
            assertEquals(72 to BuddyClips.NOW, s.at.value!!.let { it.x to it.clip })
        }
    }

    @Test
    fun `however narrow the view is, it dances in that, and never holds up the app`() = runTest {
        for (wide in listOf(1, 3, 20, 40, 60, 80, 86, 87, 110)) {
            view = 72 - wide / 2 until 72 - wide / 2 + wide
            stroll(room) { s ->
                // So often in one moment is a round that never lets go of the thread all of the app is on.
                var moment = -1L
                var often = 0
                s.looks = { if (currentTime == moment) check(++often < 10_000) { "in $wide columns it never lets go" } else { moment = currentTime; often = 0 }; view }
                s.music = { true }
                val seen = mutableSetOf<Int>()
                pass(s, 12_000) { seen += it.x }
                val far = minOf(26, (wide * 0.3f).toInt())
                assertTrue(seen.all { it in 72 - far..72 + far }, "in $wide columns it goes to ${seen.min()}..${seen.max()}")
                if (wide >= 20) assertEquals(72 - far to 72 + far, seen.min() to seen.max(), "in $wide columns")
            }
        }
    }

    @Test
    fun `where nothing moves it is there, and never on its way`() {
        val s = GardenStroll({ 0L }, { luck })
        s.looks = { view }
        s.put(meadow)
        assertEquals(286, s.at.value!!.x)
        view = 250..386
        s.keepUp(meadow)
        assertEquals(286, s.at.value!!.x, "still in sight")
        view = 600..736
        s.keepUp(meadow)
        assertEquals(668, s.at.value!!.x)
        view = 160..296
        s.keepUp(meadow)
        assertEquals(286, s.at.value!!.x, "at home again")
        s.hatched(348 to 224)
        assertEquals(GardenSpot(348, 224), s.at.value)
    }
}
