package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenClose
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Where there is more in the window than the land's picture has: over that is the sky, and under it is more of the ground. */
@OptIn(ExperimentalTestApi::class)
class GardenBeyondTest : GardenRig() {
    private companion object {
        const val WOOD = "#305a30"
        const val LEAF = "#58a048"
        const val AIR = "#88bbee"
        const val STONE = "#8a6070"
        val WOODS = 340..639
    }

    private fun ink(hex: String) = Color(0xFF000000 or hex.drop(1).toLong(16))

    /** Its land in layers, with woods up to its first row, and a row of stones that lie on its grass. */
    private fun wooded(p: GardenPicture): GardenPicture = p.copy(
        crown = 0, sky = List(p.wide) { 100 }, palette = p.palette + mapOf("w" to WOOD, "o" to STONE),
        rows = p.rows.mapIndexed { y, row ->
            String(CharArray(p.wide) { x -> if (y < 140 && x in WOODS) 'w' else if (y < 100 && row[x] == 's') '.' else if (y in 170..175 && x % 100 < 50) 'o' else row[x] })
        },
        behind = GardenBehind(sky = GardenPicture(wide = 4, tall = 140, palette = mapOf("a" to AIR), rows = List(140) { "aaaa" })),
    )

    /** All of the land in a window that is higher than that, one of its pixels on one of the screen's. */
    private fun all(land: (GardenPicture) -> GardenPicture = ::wooded, test: ComposeUiTest.(PixelMap, Int) -> Unit) = runComposeUiTest {
        far = true
        inLayers = land
        size = DpSize(900.dp, 900.dp)
        visit = visits(close = GardenClose.here(0f))
        show()
        until("the land") { there("hut") }
        pass(1_500)
        assertEquals(1f, pixel())
        test(onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap(), (node("silo").fetchSemanticsNode().positionInRoot.y - onNodeWithTag(GARDEN_TAG).fetchSemanticsNode().positionInRoot.y).roundToInt() - 100)
    }

    @Test
    fun `they see where the woods end, and the sky over them`() = all { screen, foot ->
        assertTrue(foot > 100, "there is much over the picture: $foot")
        for (x in listOf(WOODS.first + 40, WOODS.first + 150, WOODS.last - 40)) {
            val leaves = (0 until foot).filter { screen[x, it] == ink(WOOD) }
            assertTrue(leaves.size > 8, "leaves over column $x")
            assertEquals(foot - leaves.first(), leaves.size, "and all the way down")
            assertTrue(leaves.first() > foot - 80, "but no trees up to the end of the sky: ${leaves.first()} $foot")
        }
        // Beside them nothing has grown.
        assertTrue((0 until foot).none { screen[100, it] == ink(WOOD) })
    }

    @Test
    fun `the leaves over the woods are as those are`() = all({ p ->
        // Four rows of one green, and four of the other.
        wooded(p).let { land -> land.copy(palette = land.palette + ("v" to LEAF), rows = land.rows.mapIndexed { y, row -> if (y / 4 % 2 == 1) row.replace('w', 'v') else row }) }
    }) { screen, foot ->
        for (x in listOf(WOODS.first + 90, WOODS.first + 150, WOODS.last - 90)) {
            val column = (foot - 24 until foot).map { screen[x, it] }
            assertTrue(column.all { it == ink(WOOD) || it == ink(LEAF) }, "at column $x: $column")
            assertEquals(12, column.count { it == ink(LEAF) }, "half of them are light, at column $x")
            assertTrue(column.zipWithNext().count { (one, next) -> one != next } in 5..6, "four rows each, at column $x")
        }
    }

    @Test
    fun `the leaves over the woods are one, at any scale`() {
        for (wide in listOf(620, 700, 830)) runComposeUiTest {
            far = true
            inLayers = ::wooded
            size = DpSize(wide.dp, 900.dp)
            visit = visits(close = GardenClose.here(0f))
            show()
            until("the land") { there("hut") }
            pass(1_500)
            assertEquals(wide / 900f, pixel(), 0.02f)
            val screen = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
            val (left, top) = node("silo").fetchSemanticsNode().positionInRoot - onNodeWithTag(GARDEN_TAG).fetchSemanticsNode().positionInRoot
            val foot = (top - 100 * pixel()).roundToInt()
            for (x in (left + (WOODS.first + 20 - 140) * pixel()).toInt()..(left + (WOODS.last - 20 - 140) * pixel()).toInt()) for (y in foot - 6..foot + 6) assertEquals(ink(WOOD), screen[x, y], "$wide wide, at $x, $y")
        }
    }

    @Test
    fun `under it the ground goes on as it is`() = all { screen, top ->
        val end = top + 200
        assertTrue(screen.height - end > 45, "there is much under the picture")
        val stones = (end until screen.height).filter { y -> (0 until screen.width).any { screen[it, y] == ink(STONE) } }
        assertTrue(stones.isNotEmpty(), "what lies on it lies there too")
        // And not from there down to the end of the window.
        assertTrue(stones.size < (screen.height - end) / 2, "${stones.size} of ${screen.height - end}")
        assertTrue((end until screen.height).all { y -> (5 until screen.width - 5).all { screen[it, y] == ink(STONE) || screen[it, y] == ink(GRASS) } })
    }
}
