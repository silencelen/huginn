package com.silencelen.huginn

import com.silencelen.huginn.data.Shares
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * The change hash both clients take of a look ([Shares.thumbHash], F3 "send
 * only a CHANGED frame"): a 64-bit hash of EVERY pixel exactly, so a typed line
 * or one changed pixel anywhere is a change. A bilinear 32 px shrink read only
 * the 2x2 pixels under each thumbnail pixel and missed whatever fell between.
 */
class ShareThumbHashTest {

    private val white = 0xFFFFFFFF.toInt()

    private fun frame(w: Int, h: Int, argb: Int = white) = IntArray(w * h) { argb }

    @Test
    fun `the same pixels give the same hash`() {
        val a = frame(1568, 705)
        assertEquals(Shares.thumbHash(a, 1568, 705), Shares.thumbHash(a.copyOf(), 1568, 705))
    }

    @Test
    fun `a typed line on a phone-size frame is a change`() {
        val w = 1568
        val h = 705
        val before = frame(w, h)
        val after = before.copyOf()
        // One row of dark "text", 300 px long, between any two thumbnail samples a bilinear shrink would take.
        for (x in 400 until 700) after[333 * w + x] = 0xFF1E1E1E.toInt()
        assertNotEquals(Shares.thumbHash(before, w, h), Shares.thumbHash(after, w, h), "a typed line was not seen")
    }

    @Test
    fun `every single pixel counts`() {
        val w = 64
        val h = 36
        val base = frame(w, h, 0xFF808080.toInt())
        val was = Shares.thumbHash(base, w, h)
        for (i in base.indices) {
            val one = base.copyOf()
            one[i] = 0xFF7F8080.toInt()
            assertNotEquals(was, Shares.thumbHash(one, w, h), "the pixel at ${i % w},${i / w} was not counted")
        }
    }

    @Test
    fun `one pixel between bilinear samples on a phone-size frame is a change`() {
        val w = 1568
        val h = 705
        val base = frame(w, h)
        val was = Shares.thumbHash(base, w, h)
        // Cells are 49 px wide and about 39 tall: these sit at a cell's edges, never under a 2x2 sample at its middle.
        for ((x, y) in listOf(0 to 0, 3 to 2, 48 to 38, 50 to 40, 1567 to 704, 780 to 351)) {
            val one = base.copyOf()
            one[y * w + x] = 0xFFFEFEFE.toInt()
            assertNotEquals(was, Shares.thumbHash(one, w, h), "the pixel at $x,$y was not counted")
        }
    }

    @Test
    fun `rows with padding hash as the packed frame - the padding is never read`() {
        val w = 100
        val h = 40
        val packed = IntArray(w * h) { (it * 2654435761L).toInt() or 0xFF000000.toInt() }
        val stride = w + 7
        val offset = 13
        val padded = IntArray(offset + h * stride) { 0x12345678 }
        for (y in 0 until h) packed.copyInto(padded, offset + y * stride, y * w, y * w + w)
        assertEquals(Shares.thumbHash(packed, w, h), Shares.thumbHash(padded, w, h, offset, stride))
        val other = padded.copyOf()
        for (y in 0 until h) for (x in w until stride) if (offset + y * stride + x < other.size) other[offset + y * stride + x] = 0
        assertEquals(Shares.thumbHash(padded, w, h, offset, stride), Shares.thumbHash(other, w, h, offset, stride))
    }
}
