package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The light round something new, and what rises from it, pixel by pixel. */
@OptIn(ExperimentalTestApi::class)
class GardenGlowTest : GardenRig() {
    private fun ComposeUiTest.seen(): PixelMap = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
    private operator fun PixelMap.get(at: Offset): Color = this[at.x.toInt(), at.y.toInt()]

    /** They are before a new one on the wall: where that is. */
    private fun ComposeUiTest.before(): Rect {
        news = mapOf("w9" to true)
        show()
        until("the flag") { there("flag.library") }
        intoLibrary()
        assertTrue(there("new.w9"))
        return node("work.w9").fetchSemanticsNode().boundsInRoot
    }

    @Test
    fun `the light is gold and less further away, and nothing about it is dark`() = runComposeUiTest {
        val work = before()
        val round = buildList { for (far in 1..9) { add(Offset(work.left - far * PX, work.center.y)); add(Offset(work.center.x, work.top - far * PX)) } }
        val turns = List(20) { pass(170); seen() }
        // They know that one by now, and see the wall as it is, which is not the same everywhere.
        until("it has been seen") { news.isEmpty() }
        runOnUiThread { visit.back() }
        settle()
        intoLibrary()
        assertTrue(!there("new.w9"))
        assertEquals(work, node("work.w9").fetchSemanticsNode().boundsInRoot)
        val wall = seen().let { all -> round.map { all[it] } }
        val lit = turns.flatMap { all -> round.map { all[it] }.zip(wall) }.filter { (lit, wall) -> lit != wall }
        assertTrue(lit.size > 200, "${lit.size}")
        // The least of it is still a little warmer than the wall there, as far as one can tell with 256 steps.
        assertEquals(listOf(), lit.filter { (lit, wall) -> lit.luminance() < wall.luminance() || lit.red - lit.blue < wall.red - wall.blue - 0.005f }.distinct())
        // At its side nothing rises that far out.
        for (all in turns) {
            val shines = (1..9).map { all[Offset(work.left - it * PX, work.top + 4 * PX)].luminance() }
            assertTrue(shines.first() >= shines.last(), "$shines")
        }
    }

    @Test
    fun `it is behind what is new, and grows stronger and weaker`() = runComposeUiTest {
        val work = before()
        val corner = Offset(work.left + PX, work.top + PX)
        val beside = Offset(work.left - 2 * PX, work.top + 2 * PX)
        val turns = List(25) { pass(130); seen().let { it[corner] to it[beside].luminance() } }
        assertEquals(1, turns.map { it.first }.toSet().size, "the work itself looks as it does")
        val strong = turns.map { it.second }
        assertTrue(strong.max() > strong.min() * 1.3f, "$strong")
    }

    @Test
    fun `small lights rise from it, and go on doing so`() = runComposeUiTest {
        val work = before()
        // The middle of one of them, before the work, is lighter than anything else there.
        fun PixelMap.lights(): List<Int> = (work.left.toInt() / PX until work.right.toInt() / PX).flatMap { x ->
            (work.top.toInt() / PX - 20 until work.bottom.toInt() / PX).filter { y -> y >= 0 && this[x * PX + 1, y * PX + 1].luminance() > 0.75f }
        }
        val rows = List(40) { pass(100); seen().lights() }
        assertTrue(rows.count { it.isNotEmpty() } > 30, "$rows")
        assertTrue(rows.flatten().let { it.max() - it.min() } > 25, "they go all the way up: $rows")
        // Wherever one is, it is higher up a moment later, or gone.
        val risen = rows.zipWithNext().count { (a, b) -> a.isNotEmpty() && b.isNotEmpty() && a.any { y -> b.any { it < y && it > y - 6 } } }
        assertTrue(risen > 20, "$risen: $rows")
    }
}
