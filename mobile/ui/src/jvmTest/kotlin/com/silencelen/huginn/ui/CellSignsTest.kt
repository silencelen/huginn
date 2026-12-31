package com.silencelen.huginn.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle

/**
 * The Screen tab drew empty boxes for Claude Code's own signs. The list is not written down here: it is every sign that huginn's server
 * has seen on a pane, in its recorded prompts and in what it looks for there.
 */
class CellSignsTest {
    private val server = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "server/appd") }.first { it.isDirectory }

    private val seen: Set<Int> = buildSet {
        val files = File(server, "test/fixtures/prompts").walkTopDown().filter { it.isFile }.toList() + File(server, "lib/pane.js")
        for (f in files) {
            val text = f.readText()
            text.codePoints().filter { it >= 0x80 }.forEach { add(it) }
            Regex("""\\u\{?([0-9a-fA-F]{4,5})""").findAll(text).forEach { add(it.groupValues[1].toInt(16)) }
        }
    }.filter { it >= 0x80 && TerminalGrid.charWidth(it) == 1 && Character.isDefined(it) && Character.getType(it).toByte() !in NOT_SEEN }.toSet()

    /** The part of a cell that has ink, `left, top, right, bottom` in shares of it, beside what lies outside; and the picture's fill. */
    private class Ink(val left: Float, val right: Float, val lit: Int, val cells: Int, val pixels: List<Boolean>)

    private fun ink(sign: Int, size: Float, bold: Boolean = false): Ink {
        val m = SkiaCellPainter(size)
        val w = ceil(m.cellWidth * 3).toInt()
        val h = ceil(m.cellHeight).toInt()
        val text = String(Character.toChars(sign))
        val bitmap = ImageBitmap(w, h)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) {
            m.drawRun(this, text, m.cellWidth + ((m.cellWidth - m.advanceOf(text, bold, false)) / 2).coerceAtLeast(0f), m.baseline, Color.White, bold, false)
        }
        val p = bitmap.toPixelMap()
        val lit = (0 until h).flatMap { y -> (0 until w).filter { x -> p[x, y].alpha > 0.35f }.map { x -> x } }
        val all = (0 until h).flatMap { y -> (0 until w).map { x -> p[x, y].alpha > 0.35f } }
        return Ink((lit.minOrNull() ?: 0) / m.cellWidth - 1, ((lit.maxOrNull() ?: 0) + 1) / m.cellWidth - 1, lit.size, (m.cellWidth * h).roundToInt(), all)
    }

    @Test
    fun `every sign the server knows from a pane is drawn, inside its cell`() {
        assertTrue(seen.containsAll(listOf(0x276F, 0x25CF, 0x273B, 0x2722, 0x23BF, 0x2610)), "the lists were not read: ${seen.size}")
        for (size in listOf(13f, 16.25f, 26f)) { // 100 %, 125 % and 200 %
            val box = ink(0xFFFFE, size) // no face has this one: the empty box
            for (sign in seen) {
                val name = "U+%04X %s at %s".format(sign, String(Character.toChars(sign)), size)
                val i = ink(sign, size)
                // A letter in the words of somebody who has a face for it, on a computer that has none: no sign of Claude Code's.
                if (Character.isLetter(sign) && i.pixels == box.pixels && !hasFace(sign)) continue
                assertTrue(i.lit > 0, "$name: nothing is drawn")
                assertTrue(i.pixels != box.pixels, "$name: an empty box")
                // A line that joins the next cell's may touch the edge; one pixel is what a soft edge takes.
                assertTrue(i.left > -0.16f && i.right < 1.16f, "$name: from ${i.left} to ${i.right} of its cell")
            }
        }
    }

    private fun hasFace(sign: Int) = FontMgr.default.matchFamilyStyleCharacter(null, FontStyle.NORMAL, null, sign)?.getUTF32Glyph(sign)?.let { it != 0.toShort() } ?: false

    @Test
    fun `no two of them look the same, and bold is heavier`() {
        val same = CellSigns.ALL.groupBy { ink(it, 26f).pixels }.values.filter { it.size > 1 }.map { g -> g.map { "%04X".format(it) }.sorted() }
        // The media keys' triangles are the plain ones, the crossed box is one sign with two numbers.
        assertEquals(setOf(listOf("23F4", "25C0"), listOf("23F5", "25B6"), listOf("2612", "26DD")), same.toSet())
        for (sign in CellSigns.ALL) assertTrue(ink(sign, 26f, bold = true).lit > ink(sign, 26f).lit, "%04X".format(sign))
    }

    @Test
    fun `a sign with a mark that asks for its coloured form is the sign alone`() {
        val m = SkiaCellPainter(14f)
        assertEquals(m.cellWidth, m.advanceOf("⚠️", bold = false, italic = false))
        assertEquals(m.cellWidth, m.advanceOf("✓️", bold = false, italic = false))
    }

    private companion object {
        val NOT_SEEN = setOf(Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE, Character.SURROGATE, Character.UNASSIGNED, Character.SPACE_SEPARATOR, Character.NON_SPACING_MARK, Character.ENCLOSING_MARK)
    }
}
