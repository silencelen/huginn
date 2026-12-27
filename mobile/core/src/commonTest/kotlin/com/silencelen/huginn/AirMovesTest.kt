package com.silencelen.huginn

import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.ui.AirSpot
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.at
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.pixels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What falls or drifts over the garden: where it is by when. */
class AirMovesTest {
    private val snow = GardenAir(wide = 64, tall = 72, rows = listOf("a"), palette = mapOf("a" to "#ffffff"), by = listOf(2.0, 9.0), sway = listOf(2.0, 5_000.0))
    private val rain = GardenAir(wide = 48, tall = 64, rows = listOf("a"), by = listOf(-42.0, 170.0))
    private val lightning = GardenAir(wide = 40, tall = 74, rows = listOf("a"), by = listOf(0.0, 0.0), every = 7_000)

    @Test
    fun it_falls_and_begins_again_at_its_own_edge() {
        assertEquals(AirSpot(0, 0), snow.at(0))
        assertEquals(AirSpot(4, 11), snow.at(1_250), "two and a half along, and two more as far as it swings")
        assertEquals(AirSpot(10, 45), snow.at(5_000), "it has swung there and back")
        assertEquals(0, snow.at(8_000)!!.y)
        assertEquals(AirSpot(6, 42), rain.at(1_000), "to the left is a place from the left as well")
        for (ms in 0L..600_000L step 977) for (it in listOf(snow, rain)) it.at(ms)!!.let { at -> assertTrue(at.x in 0 until it.wide && at.y in 0 until it.tall && at.strikes == null, "$ms: $at") }
        // Numbers nobody has thought of.
        assertEquals(AirSpot(0, 0), GardenAir(wide = 4, tall = 4, rows = listOf("a"), sway = listOf(3.0, 0.0)).at(700))
        assertEquals(AirSpot(0, 0), GardenAir(wide = 4, tall = 4, rows = listOf("a"), sway = listOf(3.0)).at(700))
    }

    @Test
    fun lightning_is_there_for_a_moment_and_somewhere_else_each_time() {
        val lit = (0L..700_000L step 10).filter { lightning.at(it) != null }
        val strokes = lit.fold(mutableListOf<MutableList<Long>>()) { all, ms -> if (all.isEmpty() || ms - all.last().last() > 500) all += mutableListOf(ms) else all.last() += ms; all }
        assertEquals(100, strokes.size)
        assertTrue(strokes.all { it.last() - it.first() < 330 }, "gone before anybody has looked up")
        assertTrue(strokes.zipWithNext().all { (a, b) -> b.first() - a.first() > 2_500 }, "and never one after the other")
        assertTrue(strokes.zipWithNext().map { (a, b) -> b.first() - a.first() }.toSet().size > 50, "nobody can count to the next one")
        val where = strokes.map { lightning.at(it.first())!!.strikes!! }
        assertTrue(where.all { it in 0f..1f } && where.map { (it * 10).toInt() }.toSet().size == 10, "$where")
        assertNull(lightning.at(0), "not at once")
        assertEquals(lightning.at(lit[0]), lightning.at(lit[0]))
    }

    @Test
    fun some_of_it_can_be_seen_through() {
        assertEquals(listOf(0xFFF3F5F1.toInt(), 0x2EF3F5F1, 0), listOf("#f3f5f1", "#f3f5f12e", "#f3f5f100").map(::argbOf).map { if (it ushr 24 == 0) 0 else it })
        assertEquals(listOf(0, 0, 0, 0, 0), listOf("#f3f5f1-1", "#f3f5f1zz", "#f3f5f", "", "f3f5f1ff0").map(::argbOf))
        assertEquals(listOf(-1, 0, 0, 0), GardenAir(wide = 2, tall = 2, rows = listOf("a"), palette = mapOf("a" to "#ffffff")).pixels().toList())
    }

    @Test
    fun what_cannot_be_painted_is_left_out() {
        val odd = listOf(snow.copy(wide = 0), snow.copy(tall = 100_000), snow.copy(rows = emptyList()), rain)
        assertEquals(listOf(rain), odd.paintable())
        assertEquals(4, List(50) { snow }.paintable().size)
    }
}
