package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.pixels
import kotlinx.serialization.json.Json
import java.awt.Rectangle
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is on its window, pixel by pixel. */
class DeskDrawingTest {
    private val sheet = Json { ignoreUnknownKeys = true }.decodeFromString(BuddySheet.serializer(), javaClass.getResource("/buddy/idle.json")!!.readText())

    /** Some of the ways it can be: a step up, to a side, the other way round, and a part of it behind the lower edge. */
    private fun ways(scale: Float): List<DeskDrawing> = DeskPictures(sheet, scale).let { p ->
        listOf(
            DeskDrawing(p, BuddyStep(0, 100, 0, 0), false, 0, 6, 6, scale), DeskDrawing(p, BuddyStep(5, 100, 0, -1), true, 0, 7, 6, scale),
            DeskDrawing(p, BuddyStep(3, 100, 2, 1), false, 0, 6, 5, scale), DeskDrawing(p, BuddyStep(3, 100, 2, -3), true, 0, 6, 8, scale),
            DeskDrawing(p, BuddyStep(0, 100, 0, 0), false, 25, 6, 6, scale), DeskDrawing(p, BuddyStep(0, 100, 0, 0), true, 200, 6, 6, scale),
        )
    }

    /** The colour that belongs at [x] and [y] of the glass. 0: none. */
    private fun DeskDrawing.at(x: Int, y: Int): Int {
        val p = pictures.pixel
        val column = Math.floorDiv(x - left - (if (mirrored) -step.dx else step.dx) * p, p)
        val row = Math.floorDiv(y - top - step.dy * p - low, p)
        if (column !in 0 until 32 || row !in 0 until 32 || low > 0 && y >= top + 31 * p) return 0
        return sheet.pixels(step.frame)[row * 32 + if (mirrored) 31 - column else column]
    }

    @Test
    fun `its window shows its picture in whole pixels, and nothing of what was there before`() {
        for (scale in listOf(1f, 1.5f, 2f)) for (way in ways(scale)) {
            val side = 34 * way.pictures.pixel
            val glass = BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB_PRE)
            val g = glass.createGraphics()
            g.color = java.awt.Color.RED
            g.fillRect(0, 0, side, side)
            g.scale(scale.toDouble(), scale.toDouble())
            g.clipRect(0, 0, side, side)
            DeskCanvas(clears = true).apply { setSize(side, side); drawing = way }.paint(g)
            g.dispose()
            for (y in 0 until side) for (x in 0 until side) assertEquals(way.at(x, y), glass.getRGB(x, y), "$x, $y of $way")
        }
    }

    @Test
    fun `its window is so many whole pixels on every scaling, and all of its picture is in it, with its feet where it stands`() {
        for (scale in listOf(1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.25f, 3f)) {
            val glass = Glass.of("one", Rectangle(1920, -200, 1280, 900), scale.toDouble(), corner = true)
            val pictures = DeskPictures(sheet, scale)
            for (i in 0..60) {
                val at = BuddySpot(1920f + 0.37f * i * i, -200f + 14.9f * i)
                val place = DeskPlace(glass, at, pictures)
                // As AWT has it on the glass, from the corner of that.
                val x = (place.box.x - 1920) * scale
                val y = (place.box.y + 200) * scale
                val side = place.box.width * scale
                assertEquals(place.box.width, place.box.height)
                for (n in listOf(x, y, side)) assertTrue(n % 1 == 0f, "$scale: $n pixels, of ${place.box}")
                val (footX, footY) = glass.pixel(at)
                assertEquals(footX - glass.pane.left to footY - glass.pane.top, x.toInt() + place.left + 16 * pictures.pixel to y.toInt() + place.top + 31 * pictures.pixel, "$scale at $at")
                val room = pictures.margin * pictures.pixel
                for (n in listOf(place.left, place.top)) assertTrue(n >= room && n + 32 * pictures.pixel + room <= side, "$scale at $at: $n in $side")
            }
        }
    }

    @Test
    fun `its outline is what is drawn`() {
        for (scale in listOf(1f, 2f)) for (way in ways(scale)) {
            val outline = way.outline()
            var seen = 0
            for (y in 0 until 34 * way.pictures.pixel) for (x in 0 until 34 * way.pictures.pixel) {
                val there = outline.contains((x + 0.5) / scale, (y + 0.5) / scale)
                if (there) seen++
                assertEquals(way.at(x, y) != 0, there, "$x, $y of $way")
            }
            assertTrue(seen > 0 || way.low == 200, "$way")
        }
    }
}
