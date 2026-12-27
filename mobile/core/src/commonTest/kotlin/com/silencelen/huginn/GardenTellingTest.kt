package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenSeats
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenStory
import com.silencelen.huginn.data.GardenTelling
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenComing
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenParty
import com.silencelen.huginn.ui.GardenPartying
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
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An evening on which an old one tells something: it comes down with those who listen, the buddy sits among them, and they climb up again. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenTellingTest {
    /** As the garden has them: the foot of the tree, three nests in it, where the buddy sits, and where they do: the one that tells is the first. */
    private val tree = 232 to 219
    private val nests = mapOf(7 to (206 to 148), 9 to (203 to 110), 8 to (256 to 138))
    private val hears = 307 to 241
    private val seats = listOf(272 to 240, 340 to 242, 372 to 243)
    private val telling = GardenTelling(day = "2026-12-25", by = 7, of = "2026-10-14", text = "We had rain, and then cake.", clouds = listOf("rain", "cake"), name = "Tavupath", old = listOf(7, 9, 8))
    private fun evening(on: GardenTelling = telling) = GardenPartying("", hears, on.old.mapIndexed { i, n -> GardenComing(n, nests.getValue(n), tree, seats[i], 52f) }, telling = on)

    private fun GardenParty.all(): List<GardenParty.Moment> = buildList { var ms = 0L; while (true) { val it = at(ms); add(it); if (it.over) return@buildList; ms += 16 } }
    private fun GardenSpot.place() = x to y

    @Test
    fun `the one that tells is the first down there and all of the others look at it`() {
        val all = GardenParty(evening(), 420 to 240, 34f).all()
        assertEquals(listOf(setOf(7), setOf(7, 9), setOf(7, 9, 8)), all.map { it.old.keys.toSet() }.filter { it.isNotEmpty() }.distinct().take(3))
        val there = all.first { it.cloud != null }
        assertEquals(seats, listOf(7, 9, 8).map { there.old.getValue(it).place() }, "it begins when all of them sit there")
        assertTrue(there.old.getValue(7).mirrored, "it looks at the buddy, on its right")
        assertFalse(there.old.getValue(9).mirrored || there.old.getValue(8).mirrored, "those who listen look at the one that tells")
        assertEquals(setOf<Int?>(7), all.map { it.by }.toSet(), "from its beginning on")
        assertEquals(hears, there.child.place())
        assertFalse(there.child.mirrored, "and so does the buddy")
        // Wherever they sit: here all of it is the other way round.
        val turned = GardenPartying("", 300 to 241, listOf(GardenComing(7, 206 to 148, tree, 340 to 240, 52f), GardenComing(9, 203 to 110, tree, 270 to 242, 52f)), telling = telling)
        val other = GardenParty(turned, 420 to 240, 34f).all().first { it.cloud != null }
        assertEquals(listOf(false, true, true), listOf(other.old.getValue(7).mirrored, other.old.getValue(9).mirrored, other.child.mirrored))
    }

    @Test
    fun `there is one cloud after the other over it and the buddy listens`() {
        val all = GardenParty(evening(), 420 to 240, 34f).all()
        val runs = all.map { it.cloud }.fold(emptyList<Pair<Int?, Int>>()) { runs, on -> if (runs.isNotEmpty() && runs.last().first == on) runs.dropLast(1) + (on to runs.last().second + 1) else runs + (on to 1) }
        assertEquals(listOf(null, 0, 1, null), runs.map { it.first })
        assertTrue(runs.drop(1).take(2).all { (_, many) -> abs(many * 16 - GardenParty.CLOUD_MS) <= 16 }, "$runs")
        val tells = all.filter { it.cloud != null }
        assertEquals(setOf(GardenSpot(hears.first, hears.second)), tells.map { it.child }.toSet(), "it does not stir")
        for ((n, seat) in listOf(9 to seats[1], 8 to seats[2])) assertEquals(setOf(GardenSpot(seat.first, seat.second)), tells.map { it.old.getValue(n) }.toSet())
        for (cloud in 0..1) {
            val ups = tells.filter { it.cloud == cloud }.map { it.old.getValue(7) }
            assertTrue(ups.all { it.place() == seats[0] && it.mirrored && it.clip == BuddyClips.NOW }, "it reads all the while")
            assertTrue(ups.take(30).any { it.up in 2..4 } && ups.drop(30).all { it.up == 0 }, "one hop with each: ${ups.map { it.up }}")
        }
        assertTrue(all.none { it.small || it.glitters != null || it.cake != null }, "nobody grows")
        assertEquals(all.indexOfLast { it.cloud != null } + 1, all.indexOfFirst { it.grown }, "that was all of it")
    }

    @Test
    fun `after that they are glad and climb up to their nests again`() {
        val all = GardenParty(evening(), 420 to 240, 34f).all()
        val after = all.dropWhile { !it.grown }
        for (n in listOf(7, 9, 8)) {
            val it = after.map { it.old[n] }
            assertTrue(it.any { spot -> spot?.clip == BuddyClips.PETTED && spot.up > 0 }, "$n is glad")
            val last = it.filterNotNull().last()
            assertTrue(abs(last.x - nests.getValue(n).first) <= 2 && abs(last.y - last.up - nests.getValue(n).second) <= 2, "$n: into its nest: $last")
            assertNull(it.last())
        }
        assertEquals(BuddyClips.PETTED, all.last().child.clip, "it waves after them")
        for ((a, b) in all.zipWithNext()) {
            assertTrue(abs(a.child.x - b.child.x) <= 5 && abs(a.child.up - b.child.up) <= 3, "${a.child} ${b.child}")
            for ((n, was) in a.old) b.old[n]?.let { assertTrue(abs(was.x - it.x) <= 4 && abs(was.y - was.up - it.y + it.up) <= 4, "$n: $was $it") }
        }
        assertTrue(all.size * 16 in 15_000..34_000, "${all.size * 16} ms")
    }

    @Test
    fun `what the buddy has to tell nobody tells for it`() {
        val all = GardenParty(evening().copy(telling = null, story = GardenStory(seq = 3, clouds = listOf("ship", "sun"), old = listOf(7, 9, 8), now = true)), 420 to 240, 34f).all()
        assertEquals(setOf<Int?>(null), all.map { it.by }.toSet())
        val tells = all.filter { it.cloud != null }
        assertTrue(tells.any { it.child.up > 0 } && tells.none { it.old.values.any { one -> one.up > 0 } })
        assertTrue(tells.first().old.values.all { it.mirrored == (it.x < hears.first) }, "all of them look at the buddy")
    }

    @Test
    fun `with nothing for a cloud it tells all the same`() {
        val all = GardenParty(evening(telling.copy(clouds = emptyList(), old = listOf(7))), 300 to 240, 34f).all()
        assertTrue(abs(all.count { it.cloud != null } * 16 - GardenParty.CLOUD_MS) <= 16)
        assertTrue(all.last().grown)
    }

    // ------------------------------------------------------------ in the garden

    private val sheet = BuddySheet(key = "a", size = 2, frames = listOf(listOf("..", "..")), clips = mapOf("now" to listOf(listOf(0.0, 500.0)), "walk" to listOf(listOf(0.0, 280.0), listOf(0.0, 280.0))))
    private val state = MutableStateFlow(BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle"))), sheet = sheet))
    private val meadow = GardenGround(stand = 286 to 240, across = 160..781, down = 226..252)
    private var view = 181..400
    private var clear = true
    private var next: GardenPartying? = evening()
    private val told = mutableListOf<String?>()
    private var stops = 0

    private fun TestScope.stroll(test: (GardenStroll) -> Unit) {
        val s = GardenStroll({ currentTime }, { 0.5f })
        s.looks = { view }
        s.clear = { clear }
        s.party = { next }
        s.partied = { told += it.telling?.day; next = null }
        s.stopped = { stops++ }
        val life = backgroundScope.launch { s.live(state, meadow) }
        runCurrent()
        test(s)
        life.cancel()
    }
    private fun TestScope.pass(ms: Long, look: () -> Unit = {}) { val end = currentTime + ms; while (currentTime < end) { advanceTimeBy(16); runCurrent(); look() } }

    @Test
    fun `what it has begun it tells to its end whatever the garden says by then`() = runTest {
        stroll { s ->
            var clouds = emptySet<Int>()
            pass(12_000) { s.feast.value?.cloud?.let { clouds = clouds + it; next = null } }
            pass(30_000) { s.feast.value?.cloud?.let { clouds = clouds + it } }
            assertEquals(setOf(0, 1), clouds, "a storm has come up, or it is their bedtime")
            assertEquals(listOf<Any?>("2026-12-25"), told.toList(), "and they have heard it")
            assertEquals(0, stops)
            assertNull(s.feast.value)
        }
    }

    @Test
    fun `they have heard it at its end and not before`() = runTest {
        stroll { s ->
            var ends = 0L
            var heard = 0L
            pass(45_000) {
                val now = s.feast.value ?: return@pass
                ends = currentTime
                if (told.isEmpty()) assertFalse(now.grown) else if (heard == 0L) heard = currentTime
            }
            assertEquals(1, told.size)
            assertTrue(heard in 1 until ends - 4_000, "they climb up before their eyes after that")
        }
    }

    @Test
    fun `whoever looks away before that has it begin again`() = runTest {
        stroll { s ->
            pass(10_000)
            assertNotNull(s.feast.value?.cloud)
            view = 700..919
            pass(3_000)
            assertNull(s.feast.value)
            assertEquals(1, stops)
            assertEquals(emptyList<String?>(), told.toList())
            // Behind a card nobody would see it.
            clear = false
            view = 181..400
            pass(8_000) { assertNull(s.feast.value) }
            clear = true
            pass(45_000)
            assertEquals(listOf<Any?>("2026-12-25"), told.toList())
        }
    }

    @Test
    fun `whoever begins to read of something else has it begin again after that`() = runTest {
        stroll { s ->
            pass(10_000)
            assertNotNull(s.feast.value?.cloud)
            s.attends = { false }
            next = null
            pass(400)
            assertNull(s.feast.value)
            assertEquals(1, stops)
            assertEquals(emptyList<String?>(), told.toList())
            s.attends = { true }
            next = evening()
            pass(45_000)
            assertEquals(listOf<Any?>("2026-12-25"), told.toList())
        }
    }

    @Test
    fun `in a narrow view it goes to where the one that tells is whole in it with the buddy`() = runTest {
        view = 200..319
        stroll { s ->
            pass(1_000)
            val at = s.feastAt!!
            assertTrue(at - 60 <= seats[0].first - 34 && hears.first + 16 <= at + 59, "with all of the cloud over it: $at")
        }
        view = 100..500
        stroll { s ->
            pass(1_000)
            assertEquals((seats[0].first + seats[2].first) / 2, s.feastAt, "with room for all of them those are in the middle")
        }
    }

    // ------------------------------------------------------------ once it can be seen

    private val nest = { n: Int -> nests.getValue(n).let { (x, y) -> GardenPlace(of = GardenPlace.ELDER, generation = n, x = x - 16, y = y - 31, wide = 32, tall = 32) } }
    private val land = GardenPicture(key = "land", wide = 900, tall = 300, tree = listOf(232, 219), places = listOf(nest(7), nest(8), nest(9)), hears = GardenSeats(at = listOf(307, 241), seats = seats.map { listOf(it.first, it.second) }), tells = GardenSeats(at = listOf(1, 2), seats = listOf(listOf(3, 4))))
    private val here = GardenState(garden = Garden(telling = telling), land = land, old = mapOf(7 to sheet, 9 to sheet, 8 to sheet))

    @Test
    fun `it begins once all who come down for it can be seen`() {
        val on = here.party()!!
        assertEquals(telling, on.telling)
        assertEquals(hears, on.at)
        assertEquals(listOf(7, 9, 8) to seats, on.coming.map { it.generation } to on.coming.map { it.seat })
        assertEquals(listOf(7, 9, 8).map(nests::getValue), on.coming.map { it.nest })
        for (not in listOf(
            here.copy(old = here.old - 9), here.copy(land = land.copy(hears = null)), here.copy(land = null), here.copy(garden = Garden()), here.copy(garden = Garden(telling = telling.copy(old = emptyList()))),
            here.copy(garden = Garden(telling = telling.copy(day = ""))),
        )) assertNull(not.party())
    }

    @Test
    fun `what the buddy has to tell itself comes first`() {
        val both = here.copy(garden = Garden(telling = telling, story = GardenStory(seq = 3, old = listOf(7), now = true)))
        assertEquals(3, both.party()?.story?.seq)
        assertNull(both.party()?.telling)
        assertEquals(telling, here.copy(garden = Garden(telling = telling, story = GardenStory(seq = 3, old = listOf(7), now = false))).party()?.telling, "it is no time for that one")
    }

    @Test
    fun `it is read as the server says it and an older one says nothing of it`() {
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
        val garden = json.decodeFromString<Garden>("""{"telling":{"day":"2026-12-25","by":7,"of":"2026-10-14","text":"We had rain, and then cake.","clouds":["rain","cake"],"name":"Tavupath","old":[7,9,8]}}""")
        assertEquals(telling, garden.telling)
        assertNull(json.decodeFromString<Garden>("""{"telling":null}""").telling)
        assertNull(json.decodeFromString<Garden>("{}").telling)
        assertNull(json.decodeFromString<Garden>("""{"telling":{"day":"2026-12-25","by":7,"name":null}}""").telling!!.name)
        val picture = json.decodeFromString<GardenPicture>("""{"key":"k","hears":{"at":[307,241],"seats":[[272,240],[340,242]]}}""")
        assertEquals(GardenSeats(at = listOf(307, 241), seats = listOf(listOf(272, 240), listOf(340, 242))), picture.hears)
        assertNull(json.decodeFromString<GardenPicture>("""{"key":"k"}""").hears)
    }
}
