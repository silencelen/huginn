package com.silencelen.huginn

import com.silencelen.huginn.data.GardenKin
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenWork
import com.silencelen.huginn.ui.GardenFit
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.TimeFormat
import com.silencelen.huginn.ui.TuneBar
import com.silencelen.huginn.ui.bareWall
import com.silencelen.huginn.ui.bars
import com.silencelen.huginn.ui.fit
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.paintingPixels
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.walked
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** How the garden and its rooms fill a view of any size, and what is said of them. */
class GardenViewTest {
    /** As the server's: a garden with four houses and six elders, and one without anybody. */
    private val full = GardenPicture(key = "g", wide = 1000, tall = 300, line = 210, seen = listOf(57, 258), walk = listOf(160, 782), stand = listOf(286, 240), rows = listOf("a"))
    private val first = full.copy(seen = listOf(152, 258), walk = listOf(160, 420))
    /** A part of a room, seven of them side by side. */
    private val part = GardenPicture(key = "p", wide = 144, tall = 300, line = 196, crown = 9, seen = listOf(72, 240), rows = listOf("a"))

    private fun GardenFit.lastRow() = top + rows - crown - 1

    @Test
    fun `it fills a view of any size and shows all that has to be seen`() {
        for ((what, p, columns, walk) in listOf(Scene("full", full, 1000, full.walked()), Scene("first", first, 1000, first.walked()), Scene("room", part, 7 * 144, 0 until 144), Scene("long room", part, 25 * 144, 0 until 3000)))
            for (density in listOf(1f, 1.5f, 2f, 2.625f, 3f, 4f))
                for ((wideDp, tallDp) in listOf(360 to 520, 411 to 640, 411 to 760, 320 to 400, 869 to 300, 640 to 700, 730 to 700, 1000 to 620, 1200 to 740, 1860 to 1000, 2500 to 1360, 1860 to 500)) {
                    val (wide, tall) = (wideDp * density).toInt() to (tallDp * density).toInt()
                    val which = "$what in $wideDp x $tallDp dp at $density"
                    val f = p.fit(wide, tall, (3 * density).toInt(), columns, walk)
                    assertTrue(f.pixel >= 1 && f.across * f.pixel >= wide && f.rows * f.pixel >= tall && (f.rows - 1) * f.pixel < tall, "$which: $f")
                    assertTrue(f.from >= 0 && f.from + f.across <= columns, "$which goes past its ends: $f")
                    assertTrue(f.crown == p.crown && f.top >= f.crown && f.lastRow() <= p.tall - 1, "$which: rows there are none of: $f")
                    // What has to be seen is seen: from the tree's top, or the works on the wall, down to where the buddy walks.
                    if (f.pixel * (p.seen[1] - p.seen[0] + 1 + p.crown) <= tall) {
                        assertTrue(f.top <= p.seen[0], "$which leaves out what stands high: $f")
                        // The very last row of the view may be cut.
                        assertTrue(f.top + (tall / f.pixel) - f.crown - 1 >= p.seen[1], "$which leaves out the ground: $f")
                    }
                    // It goes along what there is, and further only where the window is wider than that.
                    if ((walk.last - walk.first + 1) * f.pixel >= wide) assertEquals(walk.first to walk.last - walk.first + 1, f.from to f.across, which)
                    else assertEquals((wide + f.pixel - 1) / f.pixel, f.across, which)
                }
    }

    private data class Scene(val what: String, val p: GardenPicture, val columns: Int, val walk: IntRange)

    @Test
    fun `on a phone it is what was agreed on`() {
        // 3 dp to a pixel, and a good two thirds of the view above the grass.
        val f = full.fit(1080, 1680, 8)
        assertEquals(GardenFit(pixel = 8, from = 160, across = 622, crown = 0, top = 57, rows = 210), f)
        // A higher one has sky over the tree.
        assertEquals(47, full.fit(1080, 1864, 8).top)
        // In a room the moulding stays at the top, and wall is left out under it.
        val r = part.fit(1080, 1680, 8, 7 * 144, 0 until 144)
        assertEquals(listOf(0, 8, 9), listOf(r.down(0), r.down(8), r.down(r.top)))
        assertTrue(r.top > 9 && r.top <= 72, "$r")
        // Where there is less on its walls than the view is wide, it begins at its left end.
        assertEquals(0, r.from)
    }

    @Test
    fun `a view with too little room for it is smaller, and one that is larger than it has larger pixels`() {
        assertEquals(1, full.fit(400, 230, 3).pixel)
        assertEquals(2, full.fit(800, 450, 3).pixel)
        assertEquals(4, full.fit(1860, 1000, 3).pixel, "300 rows are not a thousand pixels")
        assertEquals(4, full.fit(3780, 700, 3).pixel, "nor a thousand columns four thousand")
        // The middle of what there is stays in the middle.
        val f = first.fit(1200, 740, 3)
        assertEquals(290, f.from + f.across / 2)
    }

    @Test
    fun `odd numbers in a picture cost nothing but the picture`() {
        val whole = full.copy(tall = 4, wide = 3, line = 2, palette = mapOf("a" to "#102030"), rows = listOf("aaa", "a?", "", "aaaaa"))
        assertTrue(whole.paintable())
        assertEquals(12, whole.pixels().size)
        assertEquals(listOf(-0xEFDFD0, 0, 0), whole.pixels().slice(3..5))
        for (bad in listOf(whole.copy(wide = 0), whole.copy(tall = -1), whole.copy(wide = 100_000), whole.copy(rows = emptyList()), whole.copy(line = 0), whole.copy(line = 4))) assertFalse(bad.paintable())
        for (odd in listOf(
            full.copy(seen = emptyList()), full.copy(seen = listOf(5000, -3)), full.copy(walk = emptyList()), full.copy(walk = listOf(900, 100)), full.copy(walk = listOf(-50, 9000)), full.copy(crown = 299), full.copy(line = 1), full.copy(line = 299),
        )) for ((wide, tall) in listOf(1 to 1, 1080 to 1700, 3000 to 40, 20 to 2000)) {
            val f = odd.fit(wide, tall, 8)
            assertTrue(f.pixel > 0 && f.from >= 0 && f.across > 0 && f.from + f.across <= 1000 && f.across * f.pixel >= wide, "$odd in $wide x $tall: $f")
            assertTrue(f.top >= f.crown && f.top + f.rows - f.crown <= 300 && f.rows * f.pixel >= tall, "$odd in $wide x $tall: $f")
        }
    }

    // ------------------------------------------------------------ works and words

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a wall that is not here yet is as the one beside it, and has no stripes`() {
        // By lamplight it has two shades in turn, over a dark floor and under a white ceiling. What stands beside that column is red.
        val lit = GardenPicture(
            key = "lit", wide = 3, tall = 60, line = 40, crown = 4, bare = 1, palette = mapOf("a" to "#808080", "b" to "#a0a0a0", "c" to "#ffffff", "f" to "#402010", "x" to "#ff0000"),
            rows = List(60) { y -> "x${if (y < 4) 'c' else if (y >= 40) 'f' else if (y % 2 == 0) 'a' else 'b'}x" },
        )
        val white = 0xFFFFFFFF.toInt()
        val wall = 0xFF909090.toInt()
        val floor = 0xFF402010.toInt()
        assertEquals(List(4) { white } + List(36) { wall } + List(20) { floor }, lit.bareWall().toList())
        for (odd in listOf(lit.copy(bare = 9), lit.copy(bare = -1), lit.copy(line = 900), lit.copy(crown = 50), lit.copy(crown = -5, line = 0), lit.copy(rows = emptyList()), lit.copy(wide = 0), lit.copy(rows = lit.rows.take(7))))
            assertEquals(60, odd.bareWall().size)
        assertEquals(0, GardenPicture().bareWall().size)
    }

    @Test
    fun `a painting and a tune as the server sends them`() {
        val painting = json.decodeFromString<GardenWork>("""{"id":"w1","kind":"painting","palette":["#ff0000","#00ff00"],"rows":["01.","1"],"hung":true}""")
        assertEquals(listOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0, 0xFF00FF00.toInt(), 0, 0), painting.paintingPixels().toList())
        assertEquals(0, GardenWork().paintingPixels().size)
        assertEquals(listOf(0, 0), painting.copy(rows = listOf("9x")).paintingPixels().toList())

        val tune = json.decodeFromString<GardenWork>("""{"id":"w2","kind":"tune","notes":[["C4",2],["rest",4],["C#4",1],["Bb3",8],["H9",2],["A4"],["A4",-3],[],["A6",1]]}""")
        assertEquals(listOf(TuneBar(0, 2, 60), TuneBar(6, 1, 61), TuneBar(7, 8, 58), TuneBar(17, 1, 93)), tune.bars())
    }

    private val utc = TimeFormat()
    private fun day(s: Int, m: Int, y: Int = 2026): Long {
        // The days before each month of a year that is no leap year.
        val before = listOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        return ((y - 1970) * 365L + (y - 1969) / 4 + before[m - 1] + s - 1) * 86_400_000 + 43_200_000
    }

    @Test
    fun `who lived when, and who has made what`() {
        val now = day(23, 12)
        val kin = GardenKin(generation = 1, name = "Wauvimi", bornAt = day(3, 9), retiredAt = day(20, 11), works = 14)
        assertEquals("Wauvimi, the first", GardenWords.who(kin))
        assertEquals(listOf("Its letter to Tavupath", "Its letter to its child", "Its letter to its child"), listOf("Tavupath", "", null).map(GardenWords::letterTo))
        assertEquals("September to November · 14 works", GardenWords.life(kin, now, utc))
        assertEquals("September · 1 work", GardenWords.life(kin.copy(retiredAt = day(30, 9), works = 1), now, utc))
        assertEquals("September 2026 to February 2027 · no works", GardenWords.life(kin.copy(retiredAt = day(2, 2, 2027), works = 0), day(1, 3, 2027), utc))
        assertEquals("September to November 2026 · 14 works", GardenWords.life(kin, day(1, 3, 2027), utc))
        assertEquals("September to December · 14 works", GardenWords.life(kin.copy(retiredAt = null), now, utc), "the one that lives now")
        assertEquals("Veneiu, 9 June", GardenWords.by("Veneiu", day(9, 6), now, utc))
        assertEquals("Veneiu, 9 June 2025", GardenWords.by("Veneiu", day(9, 6, 2025), now, utc))
        assertEquals("Veneiu", GardenWords.by("Veneiu", null, now, utc))
        assertEquals("", GardenWords.by("", null, now, utc))
        assertEquals(listOf("first", "twelfth", "13th", "21st", "22nd", "23rd", "111th", "112th"), listOf(1, 12, 13, 21, 22, 23, 111, 112).map(GardenWords::nth))
        assertEquals(listOf("Art museum", "Tea house"), listOf("art-museum", "tea-house").map(GardenWords::house))
    }
}
