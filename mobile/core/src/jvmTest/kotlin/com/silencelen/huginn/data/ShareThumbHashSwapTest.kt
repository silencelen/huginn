package com.silencelen.huginn.data

import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * F3 "send only a CHANGED frame", from the re-check of the C3 fix round: the
 * change hash used to keep only the SUM of the grey of the pixels in each cell of
 * a 32x18 grid, which does not see where in its cell the ink sits, nor its colour
 * beyond R*3 + G*6 + B:
 * - the same glyphs in another order inside one cell ("12" becomes "21", a
 *   clock's 12:21 becomes 12:12, a swapped word) left every sum as it was;
 * - a pixel that changed to another colour of the same weighted grey (a red mark
 *   turning green) did the same.
 * The watch never sent those screens. Decided: [Shares.thumbHash] is a 64-bit
 * hash of every pixel exactly, and the phone's PlaneHash is the same hash.
 */
class ShareThumbHashSwapTest {
    private val w = 1568
    private val h = 705
    private val white = 0xFFFFFFFF.toInt()
    private val ink = 0xFF1E1E1E.toInt()

    /** A "1": a bar two pixels wide, twelve high. */
    private val one = (0 until 12).flatMap { y -> listOf(2 to y, 3 to y) }

    /** A "2": top, right half, middle, left half, bottom. */
    private val two = (0..5).map { it to 0 } + (1..5).map { 5 to it } + (0..5).map { it to 6 } +
        (7..10).map { 0 to it } + (0..5).map { it to 11 }

    private fun text(glyphs: List<List<Pair<Int, Int>>>, x0: Int = 52, y0: Int = 45): IntArray {
        val px = IntArray(w * h) { white }
        glyphs.forEachIndexed { i, g -> for ((dx, dy) in g) px[(y0 + dy) * w + x0 + i * 8 + dx] = ink }
        return px
    }

    @Test
    fun `two glyphs that swap places inside one cell are a change`() {
        // x 52..65 and y 45..56 lay in one cell of the old 32x18 grid over 1568x705 (49 x 39 px each).
        val before = text(listOf(one, two))
        val after = text(listOf(two, one))
        assertNotEquals(
            Shares.thumbHash(before, w, h),
            Shares.thumbHash(after, w, h),
            "\"12\" became \"21\" on screen and the change hash did not move: the watch never sends it",
        )
    }

    @Test
    fun `a clock 12-21 that becomes 12-12 is a change`() {
        val before = text(listOf(one, two, two, one), x0 = 700, y0 = 20)
        val after = text(listOf(one, two, one, two), x0 = 700, y0 = 20)
        assertNotEquals(Shares.thumbHash(before, w, h), Shares.thumbHash(after, w, h), "12:21 became 12:12 and the hash did not move")
    }

    @Test
    fun `a pixel that changes to another colour of the same grey is a change`() {
        val before = IntArray(w * h) { white }.also { it[300 * w + 300] = 0xFF5A0000.toInt() } // grey 90*3 = 270
        val after = IntArray(w * h) { white }.also { it[300 * w + 300] = 0xFF002D00.toInt() } // grey 45*6 = 270
        assertNotEquals(
            Shares.thumbHash(before, w, h),
            Shares.thumbHash(after, w, h),
            "a red pixel turned green and the change hash did not move",
        )
    }

    @Test
    fun `the same pixels in another shape are a change`() {
        // A turned phone: the same run of pixels, rows of another length.
        val px = IntArray(w * h) { white }.also { it[5] = ink }
        assertNotEquals(Shares.thumbHash(px, w, h), Shares.thumbHash(px, h, w), "a turned frame of the same pixels was not seen")
    }

    @Test
    fun `two neighbours that trade colours are a change`() {
        val before = IntArray(w * h) { white }.also { it[400 * w + 10] = 0xFF102030.toInt(); it[400 * w + 11] = 0xFF302010.toInt() }
        val after = IntArray(w * h) { white }.also { it[400 * w + 10] = 0xFF302010.toInt(); it[400 * w + 11] = 0xFF102030.toInt() }
        assertNotEquals(Shares.thumbHash(before, w, h), Shares.thumbHash(after, w, h), "two pixels that traded places were not seen")
    }

    /**
     * It runs about once a second for as long as a watch lasts. A quarter of that
     * second is the bound here; the measured figure is printed for the record.
     */
    @Test
    fun `one hash of a 1920x1080 frame takes a few ms`() {
        val fw = 1920
        val fh = 1080
        val px = IntArray(fw * fh) { (it * 2654435761L).toInt() or 0xFF000000.toInt() }
        var sink = 0L
        val cold = System.nanoTime()
        sink = sink xor Shares.thumbHash(px, fw, fh)
        val coldMs = (System.nanoTime() - cold) / 1e6
        repeat(30) { sink = sink xor Shares.thumbHash(px, fw, fh) }
        val runs = (1..20).map {
            val t = System.nanoTime()
            sink = sink xor Shares.thumbHash(px, fw, fh)
            (System.nanoTime() - t) / 1e6
        }.sorted()
        val median = runs[runs.size / 2]
        println("[share-hash] 1920x1080: median %.2f ms, best %.2f ms, first (cold) %.2f ms (%d)".format(median, runs.first(), coldMs, sink and 1))
        assertTrue(median < 250.0, "one hash of a 1920x1080 frame took $median ms")
    }
}
