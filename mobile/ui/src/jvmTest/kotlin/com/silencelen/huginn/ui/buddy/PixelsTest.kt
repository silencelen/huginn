package com.silencelen.huginn.ui.buddy

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a picture's pixels become: the same ones, whatever they cover, also when they are painted larger over something. */
class PixelsTest {
    @Test
    fun `every pixel is where it was, in its own colour`() {
        val ink = intArrayOf(0xFFCC2200.toInt(), 0, 0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF123456.toInt(), 0x0000FF00)
        val map = bitmapOf(ink, 3, 2).toPixelMap()
        assertEquals(3 to 2, map.width to map.height)
        for (i in ink.indices) {
            val c = map[i % 3, i / 3]
            if (ink[i] ushr 24 == 0) assertEquals(0f, c.alpha, "$i") else assertEquals(Color(ink[i]), c, "$i")
        }
    }

    @Test
    fun `it is painted from as it is, and not from a copy each time`() = assertTrue(bitmapOf(IntArray(6) { 0xFF123456.toInt() }, 3, 2).asSkiaBitmap().isImmutable)

    @Test
    fun `what a damaged one lacks is see-through`() {
        val map = bitmapOf(intArrayOf(0xFFCC2200.toInt()), 2, 2).toPixelMap()
        assertEquals(listOf(1f, 0f, 0f, 0f), listOf(map[0, 0], map[1, 0], map[0, 1], map[1, 1]).map { it.alpha })
    }

    @Test
    fun `one that is see-through in part lets so much through, and is larger with hard edges`() {
        val image = bitmapOf(intArrayOf(0x80FF0000.toInt(), 0xFF00FF00.toInt(), 0, 0x40FFFFFF), 2, 2)
        val out = ImageBitmap(8, 8)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(out), Size(8f, 8f)) {
            drawRect(Color.Blue)
            drawImage(image, dstSize = IntSize(8, 8), filterQuality = FilterQuality.None)
        }
        val map = out.toPixelMap()
        fun near(want: Triple<Float, Float, Float>, x: Int, y: Int) {
            val c = map[x, y]
            assertTrue(abs(c.red - want.first) < 0.01f && abs(c.green - want.second) < 0.01f && abs(c.blue - want.third) < 0.01f, "$x, $y is $c")
        }
        for (x in 0..3) for (y in 0..3) near(Triple(0.502f, 0f, 0.498f), x, y)
        for (x in 4..7) for (y in 0..3) near(Triple(0f, 1f, 0f), x, y)
        for (x in 0..3) for (y in 4..7) near(Triple(0f, 0f, 1f), x, y)
        for (x in 4..7) for (y in 4..7) near(Triple(0.251f, 0.251f, 1f), x, y)
    }
}
