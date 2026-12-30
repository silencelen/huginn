package com.silencelen.huginn.ui

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.Path
import org.jetbrains.skia.Rect
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The signs Claude Code draws with, for a cell [cell] pixels wide: its prompt, its bullet, its spinner, its boxes and its arrows.
 *
 * ⚠ THE BUNDLED IBM PLEX MONO HAS NONE OF THEM, and skia draws an empty box for a glyph a face lacks: it does not look for one
 * elsewhere, as a text layout would. The phone's own fonts have them, so only the desktop showed boxes. They are drawn here and not taken
 * from the computer's fonts: which of those has a ⎿ or a ✻, and how wide, differs from one computer to the next, and a sign that is a
 * little wider than its cell moves everything after it. What is not in this list comes from those fonts all the same
 * ([SkiaCellPainter]).
 *
 * Everything is measured in cells, from the middle of the cell: one across, and as high as the face's capitals go. So a sign is as sharp
 * at 125 % as at 200 %.
 */
internal class CellSigns(private val cell: Float) {

    /** What is filled and what is drawn as a line, with the line's width in cells. */
    private class Sign(val fill: Path, val line: Path, val width: Float)

    private val made = HashMap<Int, Sign?>()
    private val paint = Paint().apply {
        isAntiAlias = true
        strokeCap = PaintStrokeCap.ROUND
        strokeJoin = PaintStrokeJoin.ROUND
    }

    fun has(sign: Int): Boolean = sign in ALL

    /** Draws [sign] in the cell that begins at [x], its middle at the height of the capitals' middle. */
    fun draw(canvas: Canvas, sign: Int, x: Float, baseline: Float, argb: Int, bold: Boolean) {
        val s = made.getOrPut(sign) { Pen().apply { draw(sign) }.done() } ?: return
        val more = if (bold) 0.05f else 0f
        canvas.save()
        canvas.translate(x + cell / 2, baseline - MIDDLE * cell)
        canvas.scale(cell, cell)
        paint.color = argb
        if (!s.fill.isEmpty) {
            paint.mode = if (bold) PaintMode.STROKE_AND_FILL else PaintMode.FILL
            paint.strokeWidth = more
            canvas.drawPath(s.fill, paint)
        }
        if (!s.line.isEmpty) {
            paint.mode = PaintMode.STROKE
            paint.strokeWidth = s.width + more
            canvas.drawPath(s.line, paint)
        }
        canvas.restore()
    }

    private class Pen {
        private val fill = Path()
        private val line = Path()
        private var width = LINE

        fun done() = if (fill.isEmpty && line.isEmpty) null else Sign(fill, line, width)

        private fun Path.shape(vararg xy: Float, close: Boolean = true): Path = apply {
            moveTo(xy[0], xy[1])
            for (i in 2 until xy.size step 2) lineTo(xy[i], xy[i + 1])
            if (close) closePath()
        }

        private fun Path.round(r: Float, x: Float = 0f, y: Float = 0f): Path = apply { addOval(Rect(x - r, y - r, x + r, y + r)) }

        private fun Path.box(l: Float, t: Float, r: Float, b: Float): Path = apply { addRect(Rect(l, t, r, b)) }

        /** The point [r] from the middle at [turn] of a full turn, clockwise from the top. */
        private fun at(r: Float, turn: Float): Pair<Float, Float> {
            val a = turn * 2 * PI
            return (r * sin(a)).toFloat() to (-r * cos(a)).toFloat()
        }

        /** A star of [n] points, [out] far, with its notches [inner] far. */
        private fun Path.star(n: Int, out: Float, inner: Float): Path = apply {
            for (i in 0 until 2 * n) {
                val (x, y) = at(if (i % 2 == 0) out else inner, i / (2f * n))
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            closePath()
        }

        /** [n] straight spokes from [from] to [to]. */
        private fun Path.spokes(n: Int, from: Float, to: Float): Path = apply {
            for (i in 0 until n) {
                val (a, b) = at(from, i / n.toFloat())
                val (c, d) = at(to, i / n.toFloat())
                moveTo(a, b); lineTo(c, d)
            }
        }

        /** [n] spokes that are thin at the middle and [thick] and round at their end. */
        private fun Path.drops(n: Int, from: Float, to: Float, thick: Float): Path = apply {
            for (i in 0 until n) {
                val turn = i / n.toFloat()
                val (ax, ay) = at(from, turn)
                val (ex, ey) = at(to - thick, turn)
                val (sx, sy) = at(thick, turn + 0.25f)
                shape(ax, ay, ex - sx, ey - sy, ex + sx, ey + sy) // round the same way as the end, or where they overlap is a hole
                round(thick, ex, ey)
            }
        }

        private fun Path.half(from: Float): Path = apply { arcTo(Rect(-R, -R, R, R), from, 180f, true); closePath() }

        private fun ring(r: Float = R) { line.round(r - LINE / 2) }

        private fun frame() { line.box(-B, -B, B, B) }

        fun draw(sign: Int) {
            when (sign) {
                0x21AF -> { line.shape(0.12f, -0.48f, -0.2f, 0.02f, 0.18f, -0.06f, -0.06f, 0.46f, close = false); line.shape(-0.24f, 0.22f, -0.06f, 0.46f, 0.16f, 0.3f, close = false) }
                0x21E7 -> line.shape(0f, -0.52f, 0.4f, -0.08f, 0.17f, -0.08f, 0.17f, 0.46f, -0.17f, 0.46f, -0.17f, -0.08f, -0.4f, -0.08f)
                0x2217 -> line.spokes(6, 0f, 0.3f)
                0x2219 -> fill.round(0.13f)
                // From the top of the cell, where the line above ends, down to the foot of the capitals and on to the right.
                0x23BF -> { width = 0.1f; line.shape(-0.24f, -0.95f, -0.24f, 0.36f, 0.44f, 0.36f, close = false) }
                0x23F4, 0x25C0 -> fill.shape(-0.42f, 0f, 0.36f, -0.46f, 0.36f, 0.46f)
                0x23F5, 0x25B6 -> fill.shape(0.42f, 0f, -0.36f, -0.46f, -0.36f, 0.46f)
                0x25B8 -> fill.shape(0.3f, 0f, -0.26f, -0.32f, -0.26f, 0.32f)
                0x23F8 -> { fill.box(-0.34f, -0.42f, -0.1f, 0.42f); fill.box(0.1f, -0.42f, 0.34f, 0.42f) }
                0x23F9 -> fill.box(-0.38f, -0.38f, 0.38f, 0.38f)
                0x25CB -> ring()
                0x25CF -> fill.round(R)
                0x25C9 -> { ring(); fill.round(0.22f) }
                0x25D0 -> { ring(); fill.half(90f) }
                0x25D1 -> { ring(); fill.half(-90f) }
                0x25D2 -> { ring(); fill.half(0f) }
                0x25D3 -> { ring(); fill.half(180f) }
                0x25EF -> ring(0.5f)
                0x25F4 -> { ring(); line.shape(-R + 0.06f, 0f, 0f, 0f, 0f, -R + 0.06f, close = false) }
                0x25F5 -> { ring(); line.shape(-R + 0.06f, 0f, 0f, 0f, 0f, R - 0.06f, close = false) }
                0x25F6 -> { ring(); line.shape(R - 0.06f, 0f, 0f, 0f, 0f, R - 0.06f, close = false) }
                0x25F7 -> { ring(); line.shape(R - 0.06f, 0f, 0f, 0f, 0f, -R + 0.06f, close = false) }
                0x25FF -> line.shape(0.38f, -0.38f, 0.38f, 0.38f, -0.38f, 0.38f)
                0x2610 -> frame()
                0x2611 -> { frame(); line.shape(-0.22f, 0.02f, -0.05f, 0.2f, 0.24f, -0.2f, close = false) }
                0x2612, 0x26DD -> { frame(); line.shape(-0.2f, -0.2f, 0.2f, 0.2f, close = false); line.shape(0.2f, -0.2f, -0.2f, 0.2f, close = false) }
                0x26A0 -> {
                    line.shape(0f, -0.46f, 0.44f, 0.38f, -0.44f, 0.38f)
                    line.shape(0f, -0.14f, 0f, 0.1f, close = false)
                    fill.round(0.065f, 0f, 0.25f)
                }
                0x26C0 -> { line.addOval(Rect(-0.42f, -0.2f, 0.42f, 0.12f)); side(-0.04f, 0.14f) }
                0x26C1 -> { line.addOval(Rect(-0.42f, -0.34f, 0.42f, -0.02f)); side(-0.18f, 0f); side(0f, 0.18f) }
                0x26F6 -> for ((sx, sy) in listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)) {
                    line.shape(sx * 0.14f, sy * B, sx * B, sy * B, sx * B, sy * 0.14f, close = false)
                }
                0x2709 -> { line.box(-0.43f, -0.3f, 0.43f, 0.3f); line.shape(-0.43f, -0.3f, 0f, 0.06f, 0.43f, -0.3f, close = false) }
                0x2714 -> { width = 0.17f; line.shape(-0.32f, 0.04f, -0.09f, 0.3f, 0.34f, -0.34f, close = false) }
                0x2718 -> { width = 0.17f; line.shape(-0.28f, -0.32f, 0.28f, 0.32f, close = false); line.shape(0.28f, -0.32f, -0.28f, 0.32f, close = false) }
                0x2722 -> fill.drops(4, 0f, 0.48f, 0.1f)
                0x2726 -> fill.star(4, 0.52f, 0.17f)
                0x2727 -> { width = 0.08f; line.star(4, 0.48f, 0.17f) }
                0x2733 -> { width = 0.1f; line.spokes(8, 0f, 0.42f) }
                0x2734 -> fill.star(8, 0.5f, 0.27f)
                0x2736 -> fill.star(6, 0.5f, 0.24f)
                0x2737 -> fill.star(8, 0.48f, 0.2f)
                0x2738 -> fill.star(8, 0.5f, 0.33f)
                0x2739 -> fill.star(12, 0.5f, 0.32f)
                0x273A -> { width = 0.05f; fill.round(0.16f); line.spokes(16, 0.16f, 0.46f) }
                0x273B -> fill.drops(6, 0f, 0.48f, 0.085f)
                0x273C -> fill.drops(6, 0.16f, 0.48f, 0.085f)
                0x273D -> fill.drops(6, 0f, 0.5f, 0.125f)
                0x276F -> { width = 0.15f; line.shape(-0.18f, -0.42f, 0.2f, 0f, -0.18f, 0.42f, close = false) }
                0x29C9 -> { line.box(-0.4f, -0.4f, 0.14f, 0.14f); line.shape(0.14f, -0.14f, 0.4f, -0.14f, 0.4f, 0.4f, -0.14f, 0.4f, -0.14f, 0.14f, close = false) }
            }
        }

        /** The edge of a flat round piece, from [top] down to [bottom]. */
        private fun side(top: Float, bottom: Float) {
            line.moveTo(-0.42f, top)
            line.lineTo(-0.42f, bottom - 0.02f)
            line.arcTo(Rect(-0.42f, bottom - 0.16f, 0.42f, bottom + 0.16f), 180f, -180f, false)
            line.lineTo(0.42f, top)
        }
    }

    companion object {
        /** Of the round signs, in cells, and half of a box's side. */
        private const val R = 0.42f
        private const val B = 0.38f
        private const val LINE = 0.09f

        /** The middle of Plex Mono's capitals above the baseline, in cells: 0.698 of an em high, at 0.6 of an em a cell. */
        private const val MIDDLE = 0.58f

        val ALL: Set<Int> = (
            listOf(0x21AF, 0x21E7, 0x2217, 0x2219, 0x23BF, 0x23F4, 0x23F5, 0x23F8, 0x23F9, 0x25B6, 0x25B8, 0x25C0, 0x25C9, 0x25CB) +
                (0x25CF..0x25D3) + 0x25EF + (0x25F4..0x25F7) + 0x25FF + (0x2610..0x2612) +
                listOf(0x26A0, 0x26C0, 0x26C1, 0x26DD, 0x26F6, 0x2709, 0x2714, 0x2718, 0x2722, 0x2726, 0x2727, 0x2733, 0x2734) +
                (0x2736..0x273D) + 0x276F + 0x29C9
            ).toSet()
    }
}
