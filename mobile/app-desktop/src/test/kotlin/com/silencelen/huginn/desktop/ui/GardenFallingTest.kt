package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.GardenFalling
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** On the nights that have many of them stars fall over the garden. */
@OptIn(ExperimentalTestApi::class)
class GardenFallingTest : GardenRig() {
    /** Each place of the garden in which some of a star is seen. */
    private fun ComposeUiTest.star(): List<Pair<Int, Int>> {
        val ink = Color(0xFFE0F0FF)
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        val zero = spot(0, 0)
        return (0 until all.height step PX).flatMap { y -> (0 until all.width step PX).filter { x -> all[x, y] == ink }.map { x -> ((x - zero.x + 1) / PX).toInt() to ((y - zero.y + 1) / PX).toInt() } }
    }

    /** Where they are in the next [ms], one list for each that falls. */
    private fun ComposeUiTest.falls(ms: Long): List<List<List<Pair<Int, Int>>>> {
        val all = ArrayList<ArrayList<List<Pair<Int, Int>>>>()
        var there = false
        for (n in 0 until ms / STEP) {
            val now = star()
            if (now.isEmpty()) there = false else { if (!there) all += ArrayList<List<Pair<Int, Int>>>(); all.last() += now; there = true }
            pass(STEP)
        }
        return all
    }

    /**
     * A night that has many of them. Each is seen whole wherever it falls: the sky ends above all that stands there, and beside the buttons
     * in the corner, which lie over everything.
     */
    private fun aNight() { night = true; late = false; falling = GardenFalling("Perseids", listOf(500, 900), "falling"); ends = List(300) { if (it < BUTTON) 66 else 0 } }

    @Test
    fun `they fall one after the other from the right to the left and each of them once`() = runComposeUiTest {
        aNight()
        show()
        assertTrue(minOf(left("camera"), left("map.open")) >= spot(BUTTON, 0).x - 1, "the buttons lie over the sky")
        val all = falls(9_000)
        assertTrue(all.size >= 5, "${all.size}")
        for (one in all.drop(1).dropLast(1)) {
            val places = one.map { star -> star.minOf { it.first } to star.minOf { it.second } }
            assertTrue(places.zipWithNext().all { (a, b) -> b.first <= a.first && b.second >= a.second }, "$places")
            assertTrue(places.size in 2..14, "$places")
        }
        assertTrue(all.map { one -> one.first().minOf { it.first } }.toSet().size > 2, "not always in the same place")
        assertEquals(1, asked.count { it == "falling" })
    }

    @Test
    fun `they are behind all that stands there`() = runComposeUiTest {
        aNight()
        // A house on the right of the silo, as it were.
        ends = List(300) { if (it in 150..175) 60 else 94 }
        show()
        // Where they fall is chance: sooner or later one of them comes by there.
        val all = ArrayList<List<Pair<Int, Int>>>()
        while (all.none { star -> star.any { it.first in 150..175 } }) { check(all.size < 2_000) { "none of them comes by there" }; all += falls(3_000).flatten() }
        for (star in all) for ((x, y) in star) assertTrue(y < ends[x], "$x, $y")
    }

    @Test
    fun `where nothing moves and on all other nights there are none`() {
        runComposeUiTest { aNight(); show(moves = false); assertEquals(emptyList(), falls(4_000)) }
        falling = null
        runComposeUiTest { show(); assertEquals(emptyList(), falls(4_000)) }
    }

    @Test
    fun `while nobody sees the app none falls`() = runComposeUiTest {
        aNight()
        show()
        assertTrue(falls(3_000).isNotEmpty())
        playing.value = false
        settle()
        assertEquals(emptyList(), falls(4_000))
        playing.value = true
        assertTrue(falls(4_000).isNotEmpty())
    }

    private companion object {
        const val STEP = 50L

        /** The first column that is under the button. */
        const val BUTTON = 170
    }
}
