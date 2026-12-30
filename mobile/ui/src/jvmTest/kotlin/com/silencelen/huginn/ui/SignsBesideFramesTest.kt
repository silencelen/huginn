package com.silencelen.huginn.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals

/** A sign between two of Claude's frame lines, on a screen of its own colours, at every scale: what stands around it is as without it. */
class SignsBesideFramesTest {
    private fun drawn(lines: List<String>, cols: Int, m: SkiaCellPainter): PixelMap {
        val grid = TerminalGrid.parse(lines, cols, Color.White, Color.Black)
        val w = ceil(m.cellWidth * cols).toInt()
        val h = ceil(m.cellHeight * lines.size).toInt()
        val bitmap = ImageBitmap(w, h)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) { drawGrid(grid, m, null, Color.White) }
        return bitmap.toPixelMap()
    }

    @Test
    fun `it takes its one cell and nothing beside, above or below it`() {
        val wrong = mutableListOf<String>()
        val at = 61
        for (size in listOf(13f, 16.25f, 19.5f, 26f)) for (style in listOf("", "\u001b[1m", "\u001b[38;2;215;119;87m", "\u001b[1;48;2;55;55;55m", "\u001b[2m")) {
            val m = SkiaCellPainter(size)
            val frame = "│".repeat(80)
            fun page(c: String) = listOf(frame, "│".repeat(at) + style + c + "\u001b[0m" + "│".repeat(80 - at - 1), frame)
            val without = drawn(page(" "), 80, m)
            for (sign in CellSigns.ALL) {
                val text = String(Character.toChars(sign))
                assertEquals(1, TerminalGrid.charWidth(sign), "%04X".format(sign))
                val with = drawn(page(text), 80, m)
                var beside = 0
                var inside = 0
                for (y in 0 until with.height) for (x in 0 until with.width) if (with[x, y] != without[x, y]) {
                    // One pixel is what a soft edge takes.
                    val here = x + 1 >= at * m.cellWidth - 1 && x <= (at + 1) * m.cellWidth + 1 && y + 1 >= m.cellHeight - 1 && y <= 2 * m.cellHeight + 1
                    if (here) inside++ else beside++
                }
                if (beside > 0 || inside == 0) wrong += "%04X at %s %s: %d beside it, %d in it".format(sign, size, style.drop(1), beside, inside)
            }
        }
        assertEquals(emptyList(), wrong)
    }
}
