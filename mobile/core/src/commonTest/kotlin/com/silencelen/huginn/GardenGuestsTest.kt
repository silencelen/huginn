package com.silencelen.huginn

import com.silencelen.huginn.data.GardenGuest
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.at
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Bees on a busy day, a snail on a slow one: each goes about its own place. */
class GardenGuestsTest {
    private fun way(kind: String, n: Int): List<GardenSpot> = GardenGuest(kind, 400, 230).let { g -> (0L..60_000 step 40).map { g.at(n, it) } }

    @Test
    fun `each stays about its place, goes on without a jump, and looks where it goes`() {
        for ((kind, room) in mapOf("bee" to (25 to 10), "butterfly" to (37 to 11), "snail" to (18 to 0), "robin" to (30 to 0))) for (n in 0..6) {
            val way = way(kind, n)
            assertTrue(way.all { abs(it.x - 400) <= room.first && abs(it.y - 230) <= room.second && it.clip == kind }, "$kind $n: ${way.minOf { it.x }}..${way.maxOf { it.x }}, ${way.minOf { it.y }}..${way.maxOf { it.y }}")
            assertTrue(way.maxOf { it.x } - way.minOf { it.x } >= room.first, "$kind $n goes somewhere")
            for ((a, b) in way.zipWithNext()) assertTrue(abs(a.x - b.x) <= 3 && abs(a.y - a.up - b.y + b.up) <= 4, "$kind $n: $a $b")
            // The pictures head to the left. It may turn round in the moment it does.
            val wrong = way.windowed(3).count { (a, b, c) -> a.x < b.x && b.x < c.x && !b.mirrored || a.x > b.x && b.x > c.x && b.mirrored }
            assertTrue(wrong <= way.size / 50, "$kind $n goes backwards $wrong times")
        }
    }

    @Test
    fun `a robin hops, a snail does not`() {
        assertTrue(way("robin", 0).any { it.up >= 3 })
        assertTrue(way("robin", 0).count { it.up > 0 } < way("robin", 0).size / 4, "it stands more than it hops")
        assertEquals(0, way("snail", 0).maxOf { it.up })
    }

    @Test
    fun `two of a kind do not go in step`() {
        for (kind in listOf("bee", "butterfly")) assertTrue(way(kind, 0).zip(way(kind, 1)).count { (a, b) -> a.x == b.x } < 400, kind)
        // A robin stands for most of the time. The next one does not hop when it does.
        assertEquals(0, way("robin", 0).zip(way("robin", 1)).count { (a, b) -> a.up > 0 && b.up > 0 })
    }

    @Test
    fun `one it does not know stays where it is`() = assertEquals(setOf(GardenSpot(400, 230, "hedgehog")), way("hedgehog", 2).toSet())

    @Test
    fun `a clip that repeats is at the same step after each round`() {
        val clip = listOf(BuddyStep(0, 100), BuddyStep(1, 50))
        assertEquals(listOf(0, 0, 1, 1, 0, 1), listOf(0L, 99, 100, 149, 150, 1_600).map { clip.at(it)!!.frame })
        assertNull(emptyList<BuddyStep>().at(5))
    }
}
