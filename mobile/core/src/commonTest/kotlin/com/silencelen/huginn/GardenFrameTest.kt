package com.silencelen.huginn

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.GardenFlight
import com.silencelen.huginn.ui.GardenFrame
import com.silencelen.huginn.ui.GardenSight
import com.silencelen.huginn.ui.fit
import kotlin.math.abs
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How close somebody is to the garden, how close they can come, and how long a flight over it takes. */
class GardenFrameTest {
    /** As the server's: one with four houses, six elders and three more lands, and one without anybody. */
    private val full = GardenPicture(key = "g", wide = 2645, tall = 300, line = 210, seen = listOf(57, 258), walk = listOf(0, 2645), stand = listOf(286, 240), flies = 48, rows = listOf("a"))
    private val first = full.copy(wide = 1000, seen = listOf(152, 258), walk = listOf(160, 420))

    private fun at(wide: Int, tall: Int, land: GardenPicture = full) = GardenFrame(land, wide, tall)
    private fun Float.isWhole() = this == floor(this)

    /** What the windows people have leave for it: a computer's, and a phone upright, turned and unfolded. */
    private val views = listOf(1345 to 750, 2505 to 1250, 645 to 450, 1082 to 1880, 2100 to 760, 1916 to 1750, 1860 to 960, 960 to 600)

    @Test
    fun `it opens about twice as close as all of it from the tree's top to the grass is`() {
        for ((wide, tall) in views) {
            val it = at(wide, tall).usual()
            val was = full.fit(wide, tall, (3 * if (tall > 1300 || wide > 2000) 2.6f else 1f).toInt())
            assertTrue(it.isWhole() && it >= was.pixel * 1.45f, "$wide x $tall: $it, and ${was.pixel} is all of it")
            val sight = at(wide, tall).sight(it)
            // Land round it on all sides, the grass it stands on, and more land than sky.
            assertTrue(wide / it >= 68, "$wide x $tall: ${wide / it} columns")
            assertTrue(sight.down(258) * it <= tall, "$wide x $tall leaves out the ground: $sight")
            assertTrue(tall / it in 95f..165f, "$wide x $tall: ${tall / it} rows")
        }
    }

    @Test
    fun `it does not jump while a window grows by a little`() {
        for (wide in listOf(1345, 2505)) {
            var was = at(wide, 400).usual()
            var changes = 0
            for (tall in 400..1300) {
                val now = at(wide, tall).usual(was)
                if (now != was) { changes++; assertTrue(tall / was !in 100f..160f, "from $was to $now at $tall, where it was right still") }
                was = now
            }
            assertTrue(changes <= 4, "$changes times")
            // Back and forth over the height at which it has changed last it changes no more.
            var last = 0
            var now = at(wide, 400).usual()
            for (tall in 400..1300) at(wide, tall).usual(now).let { if (it != now) last = tall; now = it }
            if (last > 0) for (tall in last - 40..last + 40) assertEquals(at(wide, last).usual(), at(wide, tall).usual(at(wide, last).usual()), "$tall")
        }
    }

    @Test
    fun `at whole pixels, and no further away than usual, it is what a view of that scale has always been`() {
        for (land in listOf(full, first, full.copy(flies = null))) for ((wide, tall) in views) for (wanted in 1..8) {
            val f = land.fit(wide, tall, wanted)
            if (f.pixel < at(wide, tall, land).usual()) continue
            assertEquals(GardenSight(f), GardenFrame(land, wide, tall).sight(f.pixel.toFloat()), "$wide x $tall at $wanted")
            val up = land.fit(wide, tall, wanted, up = 69)
            assertEquals(GardenSight(up), GardenFrame(land, wide, tall).sight(up.pixel.toFloat(), up = 69), "$wide x $tall at $wanted, with somebody up there")
        }
    }

    @Test
    fun `it goes from the closest to all of the land in the view`() {
        for ((wide, tall) in views) {
            val it = at(wide, tall)
            assertTrue(it.whole * 2645 <= wide + 1 && it.whole * 2645 >= wide * 0.99f, "$wide x $tall: ${it.whole}")
            assertTrue(it.closest.isWhole() && it.closest > it.usual() && tall / it.closest >= 56, "$wide x $tall: ${it.closest}")
            // Closest, the buddy is a good part of the view and still all in it.
            assertTrue(32 * it.closest <= tall * 0.6f && 32 * it.closest <= wide * 0.65f, "$wide x $tall")
        }
        // A small garden in a large window has no edges either.
        for (small in listOf(first, first.copy(wide = 500))) for ((wide, tall) in views) {
            val it = at(wide, tall, small)
            assertTrue(it.sight(it.whole).let { s -> s.across * s.pixel >= wide - 0.5f && s.from >= 0 && s.from + s.across <= small.wide + 0.01f }, "${small.wide} in $wide x $tall")
            assertTrue(it.usual() >= it.whole)
        }
    }

    @Test
    fun `it rests at whole pixels or with all of the land in view`() {
        for ((wide, tall) in views) {
            val it = at(wide, tall)
            var x = it.whole * 0.5f
            while (x < it.closest * 1.5f) {
                val rest = it.rest(x)
                assertTrue(rest.isWhole() || rest == it.whole, "$x rests at $rest")
                assertTrue(rest in it.whole..it.closest)
                x *= 1.03f
            }
            for (n in 1..it.closest.toInt()) assertEquals(n.toFloat(), it.rest(n.toFloat()))
        }
    }

    @Test
    fun `whoever turns the wheel once is closer or further away by then`() {
        val it = at(1345, 750)
        for (from in listOf(it.whole) + (1..it.closest.toInt()).map(Int::toFloat)) {
            if (from < it.closest) assertTrue(it.settles(from, from * 1.1f) > from, "closer than $from")
            if (from > it.whole) assertTrue(it.settles(from, from / 1.1f) < from, "not so close as $from")
            assertEquals(from, it.settles(from, from * 1.01f), "a finger that trembles")
        }
        assertEquals(6f, it.settles(3f, 6.2f))
    }

    @Test
    fun `whoever stops between two scales goes on a little rather than back`() {
        val frame = at(1345, 750)
        assertEquals(2f, frame.settles(6f, 2.42f))
        assertEquals(3f, frame.settles(1f, 2.42f))
        // But no more than half of it further than they have gone.
        assertEquals(2f, frame.settles(6f, 1.8f))
        assertEquals(frame.whole, frame.settles(6f, frame.whole))
        assertEquals(frame.closest, frame.settles(6f, frame.closest))
    }

    @Test
    fun `step by step it goes all the way there and back`() {
        for ((wide, tall) in views) {
            val it = at(wide, tall)
            val steps = generateSequence(it.whole) { on -> it.step(on, 1).takeIf { next -> next > on } }.toList()
            assertEquals(it.closest, steps.last())
            assertTrue(steps.size in 4..16, "$wide x $tall: $steps")
            val back = generateSequence(it.closest) { on -> it.step(on, -1).takeIf { next -> next < on } }.toList()
            assertEquals(it.whole, back.last())
            assertTrue(back.size in 4..16, "$wide x $tall: $back")
        }
    }

    @Test
    fun `between two scales nothing jumps`() {
        for (land in listOf(full, first)) for ((wide, tall) in views) {
            val it = at(wide, tall, land)
            var x = it.whole
            var was: Pair<Float, Float>? = null
            while (x < it.closest) {
                if (!x.isWhole()) {
                    val s = it.sight(x)
                    val now = (s.top * x) to (s.from * x)
                    was?.let { (top, _) -> assertTrue(abs(top - now.first) < 0.008f * now.first + 0.02f * tall, "$wide x $tall at $x: ${was?.first} and then ${now.first}") }
                    was = now
                }
                x *= 1.007f
            }
        }
    }

    /** What part of the view is over the row in which the land begins. */
    private fun GardenFrame.over(pixel: Float) = sight(pixel).down(line) * pixel / tall

    @Test
    fun `the further out somebody is the lower is the ground, and what is walked on stays in the view`() {
        for (land in listOf(full, first, full.copy(flies = null))) for ((wide, tall) in views) {
            val it = at(wide, tall, land)
            val all = it.over(it.whole)
            // All of it is a strip of land under one large sky. Where that is a high one it is as low as the grass leaves it.
            val grass = 1 - (258 - 210 + 1) * it.whole / tall
            assertTrue(all in 0.84f..0.86f || all < 0.86f && all > grass - 0.01f, "$wide x $tall: at $all, with grass from $grass on")
            if (land.wide > 2000) assertTrue(all in 0.84f..0.86f, "$wide x $tall: at $all")
            // It goes there with every bit, and at no scale at once.
            var pixel = it.usual()
            var was = it.over(pixel)
            assertTrue(was < 0.75f, "$wide x $tall: as usual it is at $was")
            while (pixel > it.whole) {
                pixel = (pixel / 1.01f).coerceAtLeast(it.whole)
                val now = it.over(pixel)
                assertTrue(now > was - 0.012f && now < was + 0.03f, "$wide x $tall at $pixel: $was and then $now")
                assertTrue(it.sight(pixel).down(258) * pixel <= tall + 1, "$wide x $tall at $pixel leaves out the ground")
                was = now
            }
        }
    }

    @Test
    fun `the sky comes down to the land at every scale, and has whole pixels wherever the land has fewer rows than they see`() {
        for ((wide, tall) in views) {
            val frame = at(wide, tall)
            assertEquals(frame.usual(), frame.sky(frame.usual()), "as close as usual it has the pixels of the land")
            var pixel = frame.whole
            while (pixel < frame.closest) {
                val sky = frame.sky(pixel)
                assertTrue(sky == pixel || sky > pixel && sky.isWhole(), "$wide x $tall at $pixel: $sky")
                val rows = (210 - frame.sight(pixel).top) * pixel / sky
                assertTrue(rows <= 210, "$wide x $tall at $pixel: $rows rows of a sky that has 210")
                pixel += 0.07f
            }
        }
    }

    @Test
    fun `somebody can look up as far as there is something, and down to the grass`() {
        val it = at(1345, 750)
        val close = 9f
        val tops = it.tops(close)
        assertEquals(0f, tops.start)
        assertTrue(tops.endInclusive + 750 / close >= 299.9f)
        assertEquals(0f, it.sight(close, top = -500f).top)
        assertEquals(tops.endInclusive, it.sight(close, top = 900f).top, 0.2f)
        // With all of it in the view there is nothing more to look up to.
        val all = it.sight(it.whole)
        assertEquals(all.top, it.sight(it.whole, top = 200f).top)
        assertTrue(all.top < 0 && all.top + 750 / it.whole > 300, "its sky goes on over it, and its ground under it: $all")
    }

    @Test
    fun `whoever flies high up is seen from further away`() {
        val it = at(1345, 750)
        val usual = it.usual()
        val back = it.seeing(69, usual)
        assertTrue(back.isWhole() && back < usual)
        val sight = it.sight(back, up = 69)
        assertTrue(sight.down(69) >= 0 && sight.down(258) * back < 750)
        // What is in the view already moves nothing.
        assertEquals(usual, it.seeing(180, usual))
        assertEquals(1f, it.seeing(69, 1f))
    }

    @Test
    fun `odd numbers in a picture cost nothing but the picture`() {
        for (odd in listOf(
            full.copy(seen = emptyList()), full.copy(seen = listOf(5000, -3)), full.copy(walk = emptyList()), full.copy(walk = listOf(900, 100)), full.copy(walk = listOf(-50, 9000)), full.copy(crown = 299), full.copy(line = 1), full.copy(line = 299), full.copy(wide = 0, tall = 0, line = 0),
        )) for ((wide, tall) in listOf(1 to 1, 1080 to 1700, 3000 to 40, 20 to 2000)) runCatching {
            val it = GardenFrame(odd, wide, tall)
            for (x in listOf(it.whole, it.usual(), it.closest, 0.7f)) it.sight(x).let { s -> assertTrue(s.pixel > 0 && s.across > 0 && s.top.isFinite() && s.from.isFinite(), "$s") }
        }.onFailure { why -> if (odd.wide > 0) throw why }
    }

    @Test
    fun `a flight begins and ends slowly, and a short one is short`() {
        assertEquals(1_700, GardenFlight.ms(2_000f))
        assertTrue(GardenFlight.ms(290f) in 700..1_100 && GardenFlight.ms(60f) in 400..600, "${GardenFlight.ms(290f)}, ${GardenFlight.ms(60f)}")
        assertEquals(GardenFlight.ms(700f), GardenFlight.ms(-700f))
        assertEquals(listOf(0f, 0.5f, 1f), listOf(-1f, 0.5f, 3f).map(GardenFlight::along))
        val steps = (0..20).map { GardenFlight.along(it / 20f) }.zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it > 0 } && steps.first() < 0.01f && steps.last() < 0.01f && steps[10] > 0.1f, "$steps")
    }
}
