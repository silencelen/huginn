package com.silencelen.huginn

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.FallingStar
import com.silencelen.huginn.ui.FallingStars
import com.silencelen.huginn.ui.steps
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** When a star falls over the garden, and where: anywhere in the sky that is in view, whatever stands before it. */
class FallingStarsTest {
    private fun way(steps: Int, wide: Int) = List(steps) { i -> listOf(0.0, 36.0, wide - 2.0 * wide * i / (steps - 1), (2.0 * wide * i / (steps - 1) - wide) / 2) }
    private fun sheet(clips: Map<String, List<List<Double>>> = mapOf(BuddyClips.NOW to way(25, 48), FallingStars.FAINT to way(15, 28))) =
        BuddySheet("falling", 48, mapOf("s" to "#ffffff"), listOf(List(48) { "s".repeat(48) }), clips, foot = listOf(4, 34))
    private val stars = sheet()

    private fun many(view: IntRange, top: Int, sheet: BuddySheet = stars, ends: (Int) -> Int) = (1..400).mapNotNull { FallingStars.next(sheet, view, top, ends, Random(it)) }

    @Test fun `it is over the columns in view and begins no higher than the first row`() {
        val all = many(500..700, 60) { 170 }
        assertEquals(400, all.size)
        for (star in all) {
            val way = stars.steps(star.clip)
            assertTrue(star.x in 500..700, "$star")
            assertTrue(way.all { star.y + it.dy >= 60 }, "$star")
            assertTrue(way.take(way.size / 2 + 1).all { star.y + it.dy < 170 }, "$star")
        }
        // Everywhere there, and mostly high up.
        assertTrue(all.minOf { it.x } < 520 && all.maxOf { it.x } > 680)
        assertTrue(all.map { it.y }.average() < 115 && all.maxOf { it.y } > 130, "${all.map { it.y }.average()}, ${all.maxOf { it.y }}")
        // Two of three are of the smaller ones.
        assertTrue(all.count { it.clip == FallingStars.FAINT } in 230..300, "${all.count { it.clip == FallingStars.FAINT }}")
    }

    @Test fun `where a house or the tree reaches up into the sky it falls beside that`() {
        // Only from column 640 on there is any sky.
        val all = many(500..700, 60) { if (it < 640) 50 else 170 }
        assertTrue(all.isNotEmpty() && all.all { star -> stars.steps(star.clip).let { way -> way.take(way.size / 2 + 1) }.all { star.x + it.dx >= 640 } })
    }

    @Test fun `where there is hardly any sky there are only the small ones and where there is none there is none`() {
        assertEquals(setOf(FallingStars.FAINT), many(0..200, 60) { 80 }.map { it.clip }.toSet())
        assertTrue(many(0..200, 60) { 70 }.isEmpty())
        assertNull(FallingStars.next(stars, IntRange.EMPTY, 0, { 100 }, Random(1)))
    }

    @Test fun `a sheet with one kind of them has those and one with none has none`() {
        for (clip in listOf(BuddyClips.NOW, FallingStars.FAINT)) assertEquals(setOf(clip), many(0..200, 0, sheet(mapOf(clip to way(9, 20)))) { 150 }.map { it.clip }.toSet())
        assertTrue(many(0..200, 0, sheet(emptyMap())) { 150 }.isEmpty())
        // One that does not move is there for as long as it says.
        assertNotNull(FallingStars.next(sheet(mapOf(BuddyClips.NOW to listOf(listOf(0.0, 40.0)))), 5..5, 10, { 40 }, Random(3))).let { assertEquals(FallingStar(BuddyClips.NOW, 5, it.y), it) }
    }

    @Test fun `the next one is a while away as long as the server says`() {
        val all = (1..500).map { FallingStars.pause(listOf(3_000, 11_000), Random(it)) }
        assertTrue(all.all { it in 3_000..11_000 } && all.min() < 3_300 && all.max() > 10_700)
        assertEquals(4_000, FallingStars.pause(listOf(4_000), Random(1)))
        // Whatever makes no sense is neither a hail of them nor for ever.
        for (odd in listOf(emptyList(), listOf(0L, 0L), listOf(-5L, 9L), listOf(9_000L, 20L), listOf(Long.MAX_VALUE, Long.MAX_VALUE), listOf(Long.MIN_VALUE, Long.MAX_VALUE)))
            for (n in 1..50) assertTrue(FallingStars.pause(odd, Random(n)) in FallingStars.LEAST_MS..FallingStars.MOST_MS, "$odd")
    }
}
