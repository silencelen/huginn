package com.silencelen.huginn

import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenDig
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenKite
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.GardenRoast
import com.silencelen.huginn.ui.GardenRoast.Done
import com.silencelen.huginn.ui.GardenSky
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStones
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val PACE = 28f

/** What can be played with the buddy on its trip: each of the four, moment by moment. */
class GardenTripGamesTest {
    private val child = GardenSpot(1_100, 226)

    // ------------------------------------------------------------ something sweet

    private fun roast(chance: Float = 0f, from: GardenSpot = child) = GardenRoast(from, 1_078 to 226, right = false, PACE, chance)
    private fun GardenRoast.now(ms: Long) = at(ms).toy as? GardenRoast.Now

    /** When it is over the fire, and when it is each of those for the first time. */
    private fun GardenRoast.when_(done: Done): Long = (0L..30_000 step 10).first { now(it)?.sweet == done }

    @Test
    fun `it goes to its fire first and then holds something white over it`() {
        val g = roast()
        assertEquals(1_100 to 226, g.at(0).child.let { it.x to it.y })
        val way = (0L..4_000 step 20).first { g.at(it).child.x == 1_078 }
        assertTrue(way in 200..700, "22 columns at a run: $way")
        assertEquals(BuddyClips.WALK, g.at(way / 2).child.clip)
        assertNull(g.now(way)?.sweet, "it sits down first")
        assertEquals(way + GardenRoast.SITS_MS, g.when_(Done.WHITE), absoluteTolerance = 30)
        assertFalse(g.at(way).child.mirrored, "the fire is on its left")
    }

    @Test
    fun `it is golden for a while and then brown and then it burns`() {
        for (chance in listOf(0f, 0.5f, 1f)) {
            val g = roast(chance)
            val white = g.when_(Done.WHITE)
            val golden = g.when_(Done.GOLDEN)
            assertEquals(GardenRoast.WHITE_MS + (chance * GardenRoast.WHITE_MORE_MS).toLong(), golden - white, absoluteTolerance = 20, "nobody knows quite when")
            assertEquals(GardenRoast.GOLDEN_MS, roast(chance).when_(Done.BROWN) - golden, absoluteTolerance = 20)
            assertEquals(GardenRoast.BROWN_MS, roast(chance).when_(Done.BURNT) - roast(chance).when_(Done.BROWN), absoluteTolerance = 20)
        }
    }

    @Test
    fun `whoever takes it out while it is golden makes it glad`() {
        val g = roast()
        assertFalse(g.take(10), "there is nothing over the fire yet")
        val golden = g.when_(Done.GOLDEN) + 100
        assertNull(g.played, "nothing has come of it so far")
        assertTrue(g.take(golden))
        assertFalse(g.take(golden + 10), "it is out already")
        assertEquals(GardenRoast.Now(Done.GOLDEN, Done.GOLDEN), g.now(golden + 100), "it looks at it")
        val eats = golden + GardenRoast.LOOKS_MS + 100
        assertEquals(GardenRoast.Now(null, Done.GOLDEN), g.now(eats))
        assertEquals(BuddyClips.PETTED, g.at(eats).child.clip)
        assertEquals(100, g.at(eats).hearts)
        assertTrue(g.at(eats).won && !g.at(eats).over)
        assertEquals(GardenPlayed(GardenGame.Kind.ROAST, done = "golden"), g.played)
        assertTrue(g.at(golden + GardenRoast.LOOKS_MS + GardenRoast.OVER_MS).over)
    }

    @Test
    fun `too soon or too late it is not as glad`() {
        val white = roast().also { it.take(it.when_(Done.WHITE) + 50) }
        val brown = roast().also { it.take(it.when_(Done.BROWN) + 50) }
        for ((g, done) in listOf(white to Done.WHITE, brown to Done.BROWN)) {
            assertEquals(done.wire, g.played?.done)
            val eats = (0L..30_000 step 10).first { g.at(it).won } + 100
            assertNull(g.at(eats).hearts, "$done")
            assertEquals(if (done == Done.WHITE) BuddyClips.POKED else BuddyClips.PETTED, g.at(eats).child.clip)
        }
    }

    @Test
    fun `whoever has had enough before there is anything over the fire has roasted nothing`() {
        val g = roast(from = GardenSpot(1_200, 226))
        assertFalse(g.at(300).over)
        g.ends(300)
        assertTrue(g.at(320).run { over && !won })
        assertNull(g.now(320)?.sweet)
        assertFalse(g.take(9_000))
        assertNull(g.played)
        // Once there is something it is taken out, and only once.
        val late = roast()
        val white = late.when_(Done.WHITE)
        late.ends(white + 100)
        late.ends(white + 9_000)
        assertEquals(Done.WHITE, late.now(white + 120)?.out)
        assertEquals("white", late.played?.done)
    }

    @Test
    fun `what nobody takes out burns and smokes and comes out by itself`() {
        val g = roast()
        val burnt = g.when_(Done.BURNT)
        assertEquals(500, g.now(burnt + 500)?.smoke!!, absoluteTolerance = 20)
        assertNull(roast().now(burnt - 100)?.smoke)
        val out = burnt + GardenRoast.LEFT_MS
        assertNull(g.now(out - 100)?.out)
        assertEquals(Done.BURNT, g.now(out + 20)?.out)
        assertEquals("burnt", g.played?.done)
        assertTrue(g.at(out + GardenRoast.LOOKS_MS + GardenRoast.OVER_MS + 20).over)
        assertNull(g.now(out + GardenRoast.LOOKS_MS + 2_000)?.smoke, "that has blown away by then")
    }

    // ------------------------------------------------------------ stones

    private val sea = listOf(2_126 to 214, 2_150 to 201, 2_167 to 196, 2_180 to 193, 2_190 to 190, 2_198 to 189, 2_204 to 188)
    private fun stones(hops: List<Pair<Int, Int>> = sea) = GardenStones(GardenSpot(2_100, 239), 2_112 to 230, right = true, hops, PACE)
    private fun GardenStones.now(ms: Long) = at(ms).toy as GardenStones.Now
    private fun GardenStones.ready(from: Long = 0) = (from..from + 20_000 step 10).first { now(it).ready }

    @Test
    fun `a stone hops as often as it was thrown well and it counts`() {
        for ((well, many) in listOf(0f to 1, 0.5f to 4, 1f to 7, 2f to 7, -1f to 1)) {
            val g = stones()
            val from = g.ready()
            assertTrue(g.throws(from, well))
            val touches = (0 until many).map { from + GardenStones.FIRST_MS + it * GardenStones.HOP_MS }
            for ((n, ms) in touches.withIndex()) {
                assertEquals(n + 1, g.now(ms + 5).count, "$well: after ${n + 1}")
                assertEquals(sea[n], g.now(ms + 5).rings.minBy { it.ms }.let { it.x to it.y })
                if (n > 0) assertEquals(n, g.now(ms - 5).count)
            }
            val last = touches.last()
            assertNull(g.now(last + 10).stone, "it has sunk")
            assertEquals(many, g.now(last + GardenStones.COUNTS_MS).count, "that is told for a while")
            assertNull(g.now(last + GardenStones.SINKS_MS + GardenStones.COUNTS_MS + 10).count)
            assertEquals(GardenPlayed(GardenGame.Kind.STONES, hops = many), g.played)
        }
    }

    @Test
    fun `it flies from its hand and over the water each time a little lower`() {
        val g = stones()
        val from = g.ready()
        assertEquals(GardenStones.Stone(2_112 + GardenStones.HAND, 230, GardenStones.HAND_UP), g.now(from).stone, "it holds one until then")
        g.throws(from, 1f)
        assertEquals(2_112 + GardenStones.HAND, g.now(from).stone!!.x)
        val high = (0 until 6).map { n -> g.now(from + GardenStones.FIRST_MS + n * GardenStones.HOP_MS + GardenStones.HOP_MS / 2).stone!!.up }
        assertEquals(26, high.first())
        assertEquals(high.sortedDescending(), high)
        assertTrue(high.last() in 1..3)
        val xs = (from until from + GardenStones.FIRST_MS + 6 * GardenStones.HOP_MS step 10).map { g.now(it).stone!!.x }
        assertEquals(xs.sorted(), xs, "always further out")
    }

    @Test
    fun `one stone at a time and the best of them counts`() {
        val g = stones()
        assertFalse(g.throws(0, 1f), "it is on its way there still")
        val first = g.ready()
        assertTrue(g.throws(first, 0.5f))
        assertFalse(g.throws(first + 500, 1f), "one is on its way")
        val second = g.ready(first + 100)
        assertEquals(first + GardenStones.FIRST_MS + 3 * GardenStones.HOP_MS + GardenStones.SINKS_MS + GardenStones.TAKES_MS, second, absoluteTolerance = 20)
        g.throws(second, 1f / 6)
        assertEquals(4, g.played?.hops, "the second one hopped twice")
        val third = g.ready(second + 100)
        g.throws(third, 5f / 6)
        assertEquals(6, g.played?.hops)
        val glad = third + GardenStones.FIRST_MS + 5 * GardenStones.HOP_MS + 200
        assertEquals(BuddyClips.PETTED, g.at(glad).child.clip, "more than ever")
        assertEquals(BuddyClips.NOW, stones().also { it.throws(it.ready(), 1f / 6) }.let { it.at(it.ready(1_000)).child.clip }, "two hops are not much")
    }

    @Test
    fun `whoever presses while one is on its way has the next one thrown as soon as there is one`() {
        val g = stones()
        g.press(0, luck = 1f)
        // It was on its way there still. The first that is seen of the stone is that it flies.
        val first = (0L..9_000 step 10).first { g.now(it).stone != null }
        assertEquals(stones().ready(), first)
        assertFalse(g.now(first).ready)
        g.press(first + 200, luck = 0f)
        g.press(first + 300, luck = 0f)
        assertEquals(7, g.now(first + 2_700).count)
        val gone = first + GardenStones.FIRST_MS + 6 * GardenStones.HOP_MS + GardenStones.SINKS_MS + GardenStones.TAKES_MS
        val second = (gone - 100..gone + 3_000 step 10).first { g.now(it).count in 1..2 }
        assertEquals(gone + GardenStones.FIRST_MS, second, absoluteTolerance = 60)
        val ends = second + GardenStones.HOP_MS + GardenStones.SINKS_MS + GardenStones.TAKES_MS
        assertTrue(g.now(ends + 2_000).ready, "only one of them: nobody has pressed since")
        // Whoever has had enough has none thrown any more.
        val done = stones()
        done.press(0, luck = 1f)
        done.ends(10)
        assertNull(done.played)
    }

    @Test
    fun `it is over when they have had enough or have forgotten it`() {
        val g = stones()
        val from = g.ready()
        g.throws(from, 1f)
        g.ends(from + 100)
        val gone = from + GardenStones.FIRST_MS + 6 * GardenStones.HOP_MS + GardenStones.SINKS_MS
        assertFalse(g.at(gone).over, "what is on its way still gets there, and is counted")
        assertTrue(g.at(gone + GardenStones.COUNTS_MS).let { it.over && it.won })
        assertFalse(g.throws(gone + 500, 1f))

        val idle = stones()
        val ready = idle.ready()
        assertFalse(idle.at(ready + GardenStones.WAITS_MS - 1_000).over)
        val end = (ready..ready + 60_000 step 100).first { idle.at(it).over }
        assertEquals(ready + GardenStones.WAITS_MS, end, absoluteTolerance = 500)
        assertFalse(idle.at(end).won)
        assertNull(idle.played, "nobody has thrown any")

        val early = stones().also { it.ends(50) }
        assertTrue(early.at(60).over, "before it was even there")
    }

    @Test
    fun `a pond has room for less and a lake too`() {
        val g = stones(sea.take(3))
        g.throws(g.ready(), 1f)
        assertEquals(3, g.played?.hops)
    }

    @Test
    fun `quick and flat is best and never away from the water`() {
        fun well(fast: Float, up: Float, right: Boolean = true) = GardenStones.well(fast, up, right, luck = 0.5f)
        assertTrue(well(520f, 0f) >= 0.99f)
        assertTrue(well(520f, 500f) < 0.7f, "too steep")
        assertTrue(well(120f, 0f) < 0.3f, "too slow")
        assertEquals(0f, well(-520f, 0f))
        assertTrue(well(-520f, 0f, right = false) >= 0.99f, "the water is on the other side")
        assertTrue(abs(GardenStones.well(300f, 40f, true, 0f) - GardenStones.well(300f, 40f, true, 1f)) in 0.2f..0.4f, "no two of them hop alike")
        assertTrue(GardenStones.pressed(0f) in 0.1f..0.2f && GardenStones.pressed(1f) >= 1f, "a press can do all of it, with luck")
    }

    // ------------------------------------------------------------ a treasure

    private fun dig(lies: Pair<Int, Int> = 2_200 to 250) = GardenDig(GardenSpot(2_100, 240), 2_060..2_280, 244..256, lies, PACE)
    private fun GardenDig.now(ms: Long) = at(ms).toy as GardenDig.Now

    /** They point there at [ms], and it is as near as that when it has dug. */
    private fun GardenDig.tries(x: Int, y: Int, ms: Long): Pair<GardenDig.Near?, Long> {
        assertTrue(point(x, y, ms))
        val digs = (ms..ms + 10_000 step 10).first { now(it).digs != null }
        val done = (digs..digs + 5_000 step 10).first { now(it).digs == null }
        assertEquals(GardenDig.DIGS_MS, done - digs, absoluteTolerance = 20)
        return now(done).near to done
    }

    @Test
    fun `it goes where they point and digs there and says how near that was`() {
        val g = dig()
        assertEquals(2_100 to 240, g.at(1_000).child.let { it.x to it.y }, "it waits for them")
        val (cold, a) = g.tries(2_080, 250, 1_000)
        assertEquals(GardenDig.Near.COLD, cold)
        assertEquals(listOf(2_080 to 250), g.now(a).holes)
        assertEquals(GardenDig.BESIDE, abs(g.at(a).child.x - 2_080), "beside it, and not in it")
        assertFalse(g.at(a).child.mirrored, "it came from the right of that")
        val (warm, b) = g.tries(2_140, 250, a + 100)
        assertEquals(GardenDig.Near.WARM, warm)
        assertTrue(g.at(b).child.mirrored && g.at(b).child.x == 2_140 - GardenDig.BESIDE, "from the left")
        val (hot, c) = g.tries(2_170, 250, b + 100)
        assertEquals(GardenDig.Near.HOT, hot)
        assertEquals(3, g.now(c).holes.size)
        val (here, d) = g.tries(2_196, 252, c + 100)
        assertEquals(GardenDig.Near.HERE, here)
        assertNull(g.played, "it is not open yet")
        assertNull(g.now(d + 100).chest?.open)
        assertEquals(GardenDig.Chest(2_196, 252, 4), g.now(d + GardenDig.RISES_MS + 50).chest)
        val open = d + GardenDig.OPENS_MS + 100
        assertNotNull(g.now(open).chest?.open)
        assertTrue(g.at(open).won && g.at(open).hearts != null && g.at(open).child.clip == BuddyClips.PETTED)
        assertEquals(GardenPlayed(GardenGame.Kind.TREASURE), g.played)
        assertFalse(g.point(2_100, 250, open), "there is nothing to be looked for any more")
        assertTrue(g.at(d + 6_000).over)
    }

    @Test
    fun `the longer they look the nearer is near enough`() {
        val g = dig()
        var ms = 1_000L
        for (n in 0 until 6) ms = g.tries(2_070 + n, 250, ms).second + 50
        // Thirty columns beside it: that was only hot at first.
        assertEquals(GardenDig.Near.HERE, g.tries(2_230, 250, ms).first)
        assertEquals(GardenDig.Near.HOT, dig().tries(2_230, 250, 1_000).first)
    }

    @Test
    fun `whoever points somewhere else on its way changes that and while it digs it is the next`() {
        val g = dig()
        g.point(2_260, 250, 1_000)
        assertEquals(BuddyClips.WALK, g.at(1_300).child.clip)
        val on = g.at(1_300).child.x
        assertTrue(on > 2_100)
        g.point(2_070, 250, 1_300)
        assertTrue(g.at(1_310).child.x <= on && !g.at(1_400).child.mirrored, "it turns round where it is")
        val digs = (1_300L..9_000 step 10).first { g.now(it).digs != null }
        assertEquals(listOf(2_070 to 250), g.now(digs + 1_000).holes, "nothing was dug where it did not go")
        g.point(2_120, 250, digs + 500)
        assertEquals(listOf(2_070 to 250), g.now(digs + 1_600).holes)
        assertNotNull(g.now(digs + 600).digs, "it ends that first")
        val second = (digs + GardenDig.DIGS_MS + 20..digs + 9_000 step 10).first { g.now(it).digs != null }
        assertEquals(listOf(2_070 to 250, 2_120 to 250), g.now(second + 1_000).holes)
    }

    @Test
    fun `nobody digs anywhere else than there and it is over when they have had enough`() {
        val g = dig()
        val (_, at) = g.tries(100, 900, 1_000)
        assertEquals(listOf(2_060 to 256), g.now(at).holes, "at the very end of it")
        g.ends(at + 100)
        assertFalse(g.point(2_100, 250, at + 150))
        assertEquals(0.5f, g.now(at + 100 + GardenDig.FADES_MS / 2).shown, 0.05f)
        assertTrue(g.at(at + 100 + GardenDig.FADES_MS).let { it.over && !it.won })
        assertNull(g.played, "they have not found it")
        val idle = dig()
        assertTrue((0L..60_000 step 100).first { idle.at(it).over } in GardenDig.WAITS_MS..GardenDig.WAITS_MS + 1_000)
    }

    // ------------------------------------------------------------ the kite

    @Test
    fun `where they see only a little of the sky it flies in the middle of that and not at its end`() {
        sky = GardenSky(2_030..2_149, top = 40)
        for (wind in 0..2) {
            val g = kite(wind)
            g.goes(0, 6_000)
            val at = mutableListOf<Float>()
            g.goes(6_000, 12_000) { ms, _ -> at += g.now(ms).x }
            assertTrue(at.all { it in 2_060f..2_132f }, "wind $wind: ${at.min()}..${at.max()}")
            // A hand at each end of it takes it nearly there.
            g.pull(2_030f, 226f, 12_000)
            g.goes(12_000, 16_000)
            assertTrue(g.now(16_000).x < 2_076, "wind $wind: ${g.now(16_000).x}")
        }
    }

    private var sky = GardenSky(2_040..2_260, top = 40)
    private fun kite(wind: Int = 1) = GardenKite(GardenSpot(2_090, 244), 2_118 to 244, 1_960..2_280, wind, { sky }, PACE)
    private fun GardenKite.now(ms: Long) = at(ms).toy as GardenKite.Now

    /** On, frame by frame, from [from] to [to]. */
    private fun GardenKite.goes(from: Long, to: Long, each: (Long, GardenGame.Moment) -> Unit = { _, _ -> }) { for (ms in from..to step 16) each(ms, at(ms)) }

    @Test
    fun `it goes up and stays there and swings a little`() {
        for (wind in 0..2) {
            val g = kite(wind)
            g.goes(0, 6_000)
            val at = mutableListOf<GardenKite.Now>()
            g.goes(6_000, 14_000) { ms, _ -> at += g.now(ms) }
            assertTrue(at.all { it.held && it.y in 45f..190f && it.x in 2_050f..2_250f }, "wind $wind: ${at.minOf { it.y }}..${at.maxOf { it.y }}")
            val swings = at.maxOf { it.x } - at.minOf { it.x }
            assertTrue(swings > 6 + 6 * wind, "wind $wind: it moves $swings")
        }
        fun high(wind: Int) = kite(wind).let { g -> g.goes(0, 6_000); var sum = 0f; var n = 0; g.goes(6_000, 16_000) { ms, _ -> sum += g.now(ms).y; n++ }; sum / n }
        assertTrue(high(0) > high(1) && high(1) > high(2), "the more wind there is the higher it flies")
    }

    @Test
    fun `it comes after the hand and the buddy runs along underneath`() {
        val g = kite()
        g.goes(0, 4_000)
        val before = g.now(4_000).x
        g.pull(2_190f, 226f, 4_000)
        assertTrue(abs(g.now(4_032).x - before) < 4, "not all at once")
        val xs = mutableListOf<Int>()
        g.goes(4_000, 6_500) { _, it -> xs += it.child.x }
        assertTrue(g.now(6_500).x > before + 60, "${g.now(6_500).x}")
        assertTrue(xs.last() > xs.first() + 60, "$xs")
        assertTrue(xs.zipWithNext { a, b -> abs(b - a) }.max() <= 3, "on its own feet")
        assertEquals(2_190f, g.now(6_500).hand.first, 1f)
        g.goes(6_500, 12_000)
        assertTrue(abs(g.at(12_000).child.x - g.now(12_000).x) < 30, "underneath")
    }

    @Test
    fun `it never leaves what they see and never touches the grass`() {
        val g = kite(2)
        var ms = 0L
        g.goes(0, 2_000)
        for (n in 0 until 40) {
            ms = 2_000L + n * 400
            g.pull(if (n % 2 == 0) 0f else 9_999f, if (n % 3 == 0) 0f else 9_999f, ms)
            g.goes(ms, ms + 400) { t, _ -> g.now(t).let { assertTrue(it.x in 2_040f..2_260f && it.y in 40f..244f - GardenKite.LOWEST + 0.01f, "$it") } }
        }
        // They go along the garden, and it goes with them.
        sky = GardenSky(2_140..2_360, top = 40)
        g.goes(ms + 400, ms + 1_000)
        assertTrue(g.now(ms + 1_000).x >= 2_140)
    }

    @Test
    fun `low enough the buddy jumps for it`() {
        val g = kite(0)
        g.goes(0, 4_000)
        var jumps = 0
        g.goes(4_000, 9_000) { _, it -> if (it.child.up > 0) jumps++ }
        assertEquals(0, jumps, "it is far too high for that")
        g.pull(2_110f, 268f, 9_000)
        var most = 0
        g.goes(9_000, 16_000) { _, it -> most = maxOf(most, it.child.up); if (it.child.up > 0) assertEquals(BuddyClips.PETTED, it.child.clip) }
        assertEquals(GardenKite.LEAP, most)
        assertNotNull((9_000L..16_000 step 16).firstOrNull { g.at(16_000).hearts != null })
    }

    @Test
    fun `given back it comes down to the buddy which is glad`() {
        val g = kite()
        g.goes(0, 2_000)
        assertNull(g.played, "it is hardly up")
        g.goes(2_000, 6_000)
        assertEquals(GardenPlayed(GardenGame.Kind.KITE), g.played, "whoever goes away now has flown it")
        g.ends(6_000)
        g.goes(6_000, 6_000 + GardenKite.LANDS_MS)
        val (x, y) = g.now(6_900).let { it.x to it.y }
        val child = g.at(6_900).child
        assertTrue(abs(x - child.x) < 22 && child.y - y in 10f..40f, "in its hands: $x $y, $child")
        assertFalse(g.now(6_900).held)
        assertTrue(g.at(7_100).won && g.at(7_100).child.clip == BuddyClips.PETTED)
        assertTrue(g.at(6_000 + GardenKite.LANDS_MS + GardenKite.GLAD_MS).over)
    }

    @Test
    fun `nobody has pulled at it for long and it comes down by itself`() {
        val g = kite()
        var over = 0L
        g.goes(0, 60_000) { ms, it -> if (it.over && over == 0L) over = ms }
        assertTrue(over in GardenKite.WAITS_MS..GardenKite.WAITS_MS + 6_000, "$over")
        val early = kite().also { it.ends(100) }
        assertTrue(early.at(120).over && !early.at(120).won)
        assertNull(early.played)
    }

    private fun assertEquals(expected: Long, actual: Long, absoluteTolerance: Long, message: String = "") = assertTrue(abs(expected - actual) <= absoluteTolerance, "$message: expected $expected, was $actual")
}
