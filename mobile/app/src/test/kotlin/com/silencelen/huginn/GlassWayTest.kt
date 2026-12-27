package com.silencelen.huginn

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.wall.CLOSE
import com.silencelen.huginn.wall.GlassLook
import com.silencelen.huginn.wall.GlassPlace
import com.silencelen.huginn.wall.GlassSpot
import com.silencelen.huginn.wall.GlassStep
import com.silencelen.huginn.wall.GlassWay
import com.silencelen.huginn.wall.LandShown
import com.silencelen.huginn.wall.LandWall
import com.silencelen.huginn.wall.art
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the buddy comes up to the glass of a locked screen: by which steps, where it stands then, and what it does there. */
class GlassWayTest {
    /** One that fills columns [left] to [right] and the rows from [top] on, with its sign over its left paw, and walks, breathes and blinks as the server has it. */
    private fun sheet(left: Int = 1, right: Int = 30, top: Int = 3, now: List<List<Double>>? = null, walk: List<List<Double>>? = null) = BuddySheet(
        key = "b", size = 32, palette = mapOf("b" to "#d89a5e", "w" to "#8a5a33"),
        frames = List(6) { n -> List(32) { y -> String(CharArray(32) { x -> if (y in top..30 && x in left..right) (if (x < left + 3 || (x + y) % 7 == n) 'w' else 'b') else '.' }) } },
        clips = mapOf("now" to (now ?: listOf(listOf(0.0, 620.0), listOf(1.0, 620.0), listOf(0.0, 480.0), listOf(2.0, 120.0), listOf(1.0, 620.0))), "walk" to (walk ?: listOf(listOf(3.0, 130.0, 0.0, -1.0), listOf(1.0, 110.0), listOf(4.0, 130.0, 0.0, -1.0), listOf(5.0, 110.0)))),
    )

    /** For how long each step of [steps] is there, and how often there is something else to be painted in that time. */
    private fun GlassWay.within(ms: Long): List<Pair<Long, GlassLook>> {
        val out = ArrayList<Pair<Long, GlassLook>>()
        var at = 0L
        for (step in stands()) { if (at >= ms) break; out += at to step.look; at += step.ms }
        return out
    }
    private fun List<Pair<Long, GlassLook>>.changes() = zipWithNext().count { (a, b) -> a.second != b.second }
    private fun List<GlassStep>.places() = groupBy { it.look.near }.mapValues { (_, all) -> all.sumOf { it.ms } }

    @Test
    fun `it comes nearer in steps and goes back by the same ones`() {
        val way = GlassWay(sheet())
        assertEquals("from its place to the glass", listOf(1 to 600L, 2 to 600L, 3 to 600L), way.comes().places().toList())
        assertEquals("on its feet all the way", listOf(3, 1, 4, 5), way.comes().map { it.look.frame }.distinct())
        assertEquals("and back", listOf(2 to 500L, 1 to 500L), way.leaves(CLOSE).places().toList())
        assertEquals("from half of the way it is not as far", listOf(1 to 500L), way.leaves(2).places().toList())
        assertEquals("and from its place there is nowhere to go", emptyList<GlassStep>(), way.leaves(1))
        assertTrue("a few pictures a second", (way.comes() + way.leaves(CLOSE)).all { it.ms >= 100 })
    }

    @Test
    fun `for a minute it knocks and rests, and then it only stands there and blinks`() {
        val way = GlassWay(sheet())
        val minute = way.within(60_000)
        val knocks = minute.filter { it.second.knocks }.map { it.first }
        assertEquals("three times, and again after some seconds", listOf(0L, 300L, 600L, 6_000L, 6_300L, 6_600L), knocks.take(6))
        assertEquals(30, knocks.size)
        assertTrue("it blinks as well", minute.any { it.second.frame == 2 })
        val later = way.within(10 * 60_000).filter { it.first >= 60_000 }
        assertTrue("nobody hears it after that", later.isNotEmpty() && later.none { it.second.knocks })
        assertTrue("but it is awake", later.any { it.second.frame == 2 })
        assertTrue("and always close to the glass", (minute + later).all { it.second.near == CLOSE })
        val rests = later.zipWithNext().filter { (a, _) -> a.second == way.still }.maxOf { (a, b) -> b.first - a.first }
        assertEquals("with nothing to paint between two blinks", LandWall.REST_MS, rests)
        assertTrue("in the first minute a picture or two a second at most: ${minute.changes()}", minute.changes() in 60..120)
        val calm = later.filter { it.first < 120_000 }.changes()
        assertTrue("and few after that: $calm", calm in 10..30)
    }

    private class Screen(val name: String, val wide: Int, val tall: Int, val density: Float)
    private val screens = listOf(
        Screen("small", 720, 1280, 2f), Screen("small and long", 720, 1600, 2f), Screen("phone", 1080, 2400, 2.625f), Screen("large", 1440, 3120, 3.5f), Screen("short", 1080, 1920, 3f),
        Screen("fold, closed", 904, 2316, 2.8125f), Screen("fold, open", 2208, 1840, 2.625f), Screen("fold, open and turned", 1840, 2208, 2.625f), Screen("tablet", 1600, 2560, 2f),
    )
    private val turned = listOf(Screen("phone, turned", 2400, 1080, 2.625f), Screen("tablet, turned", 2560, 1600, 2f), Screen("small, turned", 1280, 720, 2f))

    /** Where it stands in the land that fills [s] by itself. */
    private fun home(s: Screen): GlassPlace = LandShown(null, night = false).art(s.wide, s.tall, s.density).let { GlassPlace(it.frame.pixel, it.home.first * it.frame.pixel - it.frame.aside(0f, 1), it.home.second * it.frame.pixel) }

    /** All that is ever painted of it on its way and close to the glass. */
    private fun GlassWay.all(places: List<GlassPlace>): List<Pair<GlassLook, GlassSpot>> =
        (comes() + stands().take(200) + leaves(CLOSE)).map { it.look }.distinct().map { it to spot(it, places[it.near - 1], argbOf("#1d4a4558")) }
    private fun GlassSpot.inks(all: (x: Int, y: Int) -> Unit) { for (i in pixels.argb.indices) if (pixels.argb[i] != 0) all(x + i % pixels.wide * pixel, y + i / pixels.wide * pixel) }

    @Test
    fun `close to the glass it is three times as large, in the lower part, and over neither the clock nor the buttons`() {
        val shapes = mapOf("a wide one" to sheet(), "a small one" to sheet(left = 4, right = 26, top = 9), "one with tall ears" to sheet(top = 0), "one that jumps" to sheet(now = List(8) { listOf(0.0, 120.0, 0.0, -(it % 5).toDouble()) }))
        for (s in screens + turned) for ((shape, sheet) in shapes) {
            val on = "$shape on ${s.name}"
            val way = GlassWay(sheet)
            val home = home(s)
            val places = way.places(home, s.wide, s.tall, s.density)!!
            assertEquals("$on: at first it is at its place", home, places.first())
            assertTrue("$on: larger with each step: ${places.map { it.pixel }}", places.zipWithNext().all { (a, b) -> a.pixel < b.pixel })
            // Forty columns are the most there can be: so many has the widest one, with the lines beside its paw.
            if (s in screens) assertTrue("$on: ${places.last().pixel} of ${home.pixel}", places.last().pixel >= if (s.tall < s.wide * 2) 2 * home.pixel else minOf(3 * home.pixel, s.wide / 40))
            assertTrue("$on: ${places.last().pixel} of ${home.pixel}", places.last().pixel <= 3 * home.pixel)
            assertEquals("$on: in the middle", s.wide / 2, places.last().x)
            val button = (80 * s.density).toInt()
            for ((look, spot) in way.all(places)) spot.inks { x, y ->
                val (right, low) = x + spot.pixel to y + spot.pixel
                assertTrue("$on: $look is over the clock at $y of ${s.tall}", y >= s.tall / 3)
                if (look.near == CLOSE) {
                    assertTrue("$on: $look goes out of the screen at $x, $y", x >= 0 && right <= s.wide && low <= s.tall)
                    assertTrue("$on: $look is over a button at $x, $y", low <= s.tall - button || x >= button && right <= s.wide - button)
                }
            }
        }
    }

    @Test
    fun `where there is no room for a larger one it stays where it is`() {
        assertNull(GlassWay(sheet()).places(GlassPlace(8, 200, 300), 400, 400, 2f))
        assertNull(GlassWay(sheet()).places(GlassPlace(8, 200, 300), 0, 0, 2f))
    }

    @Test
    fun `at its place it is just as it is in the land, and the ground stays where it is as it jumps`() {
        val way = GlassWay(sheet())
        val shade = argbOf("#1d4a4558")
        val one = way.spot(GlassLook(1, 0), GlassPlace(8, 540, 1600), shade)
        val all = ArrayList<Pair<Int, Int>>().also { all -> one.inks { x, y -> all += x to y } }
        assertEquals("its first column, fifteen from the middle of its feet, and the row of its ears", listOf(540 - 15 * 8, 1600 - 28 * 8, 8), listOf(all.minOf { it.first }, all.minOf { it.second }, one.pixel))
        fun GlassSpot.row(y: Int) = (0 until pixels.wide).filter { pixels.argb[(y - this.y) / pixel * pixels.wide + it] != 0 }.let { if (it.isEmpty()) null else x + it.first() * pixel to x + (it.last() + 1) * pixel }
        assertEquals("the ground under it is dark, eight to each side", 540 - 8 * 8 to 540 + 8 * 8, one.row(1600))
        val knock = way.spot(way.stands().first().look, GlassPlace(24, 540, 2100), shade)
        val still = way.spot(way.still!!, GlassPlace(24, 540, 2100), shade)
        assertEquals("and it is there all the time", still.row(2100), knock.row(2100))
        assertEquals("while it goes up by one of its pixels", still.row(2100 - 28 * 24), knock.row(2100 - 29 * 24))
        assertNull(still.row(2100 - 29 * 24))
    }

    @Test
    fun `as it knocks there are some short lines beside the paw with the sign, and only then`() {
        val way = GlassWay(sheet(left = 3))
        val steps = way.comes() + way.stands().take(100) + way.leaves(CLOSE)
        assertTrue(steps.count { it.look.knocks } > 3)
        for (step in steps) {
            // Where they are: the columns to the left of its paw, which begins thirteen from the middle of its feet, and the rows over the ground.
            val (columns, rows) = HashSet<Int>() to HashSet<Int>()
            way.spot(step.look, GlassPlace(24, 540, 2100), 0).inks { x, y -> if (x < 540 - 13 * 24) { columns += (540 - x) / 24 - 13; rows += (2100 - y) / 24 } }
            if (!step.look.knocks) { assertEquals("${step.look}", emptySet<Int>(), rows); continue }
            assertEquals("three of them", 3, rows.count { it + 1 !in rows })
            assertTrue("as high as its paw is: $rows", 8 in rows && rows.all { it in 4..13 })
            assertTrue("next to it, but not on it: $columns", 1 !in columns && 3 in columns && columns.all { it <= 5 })
        }
    }

    @Test
    fun `pictures with odd numbers in them have fewer steps, and never one of no time`() {
        assertNull("no pictures", GlassWay(BuddySheet()).still)
        assertNull("nothing in them", GlassWay(sheet().copy(palette = emptyMap())).still)
        assertNull("none for now", GlassWay(sheet(now = listOf(listOf(77.0, 600.0)))).still)
        for (none in listOf(BuddySheet(), sheet().copy(palette = emptyMap()))) GlassWay(none).run { assertEquals(emptyList<GlassStep>(), comes() + leaves(CLOSE) + stands().take(5)); assertNull(places(GlassPlace(8, 540, 1600), 1080, 2400, 2.625f)) }
        val quick = GlassWay(sheet(now = listOf(listOf(0.0, 0.0), listOf(1.0, Double.NaN), listOf(1.0, -5.0)), walk = listOf(listOf(3.0, 1.0), listOf(99.0, 100.0))))
        assertNotNull(quick.still)
        assertTrue((quick.comes() + quick.leaves(CLOSE) + quick.stands().take(300)).all { it.ms >= 100 })
        val slow = GlassWay(sheet(now = listOf(listOf(0.0, 60_000.0), listOf(1.0, 60_000.0)), walk = emptyList()))
        assertEquals("one that has no steps glides", listOf(1 to 600L, 2 to 600L, 3 to 600L), slow.comes().places().toList())
        assertEquals("and one that breathes slowly knocks as any other does", 30, slow.within(60_000).count { it.second.knocks })
    }
}
