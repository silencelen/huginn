package com.silencelen.huginn.ui.pair

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The QR the desktop draws for a phone to scan: rows of '0'/'1' from huginn
 * core (quiet zone included) to square modules on a white plate.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class QrPlateTest {

    /** An N×N grid with a 4-module quiet zone and a checker inside it. */
    private fun rows(n: Int, ink: (Int, Int) -> Boolean = { x, y -> (x + y) % 2 == 0 }): List<String> =
        (0 until n).map { y ->
            (0 until n).joinToString("") { x ->
                val inside = x in QR_QUIET until n - QR_QUIET && y in QR_QUIET until n - QR_QUIET
                if (inside && ink(x, y)) "1" else "0"
            }
        }

    @Test
    fun `rows of size N give N by N modules with the quiet zone intact`() {
        val n = 29 // version 1 (21) plus 4 on each side
        val m = assertNotNull(QrMatrix.parse(n, rows(n)))
        assertEquals(n, m.size)
        val spec = assertNotNull(qrDrawSpec(m, maxSidePx = 1000, darkTheme = false))
        assertEquals(n * n, spec.cells, "every module is drawn, light ones as plate")
        assertEquals(n * spec.modulePx, spec.sidePx, "the plate is a whole number of modules")
        val expectedDark = rows(n).sumOf { r -> r.count { it == '1' } }
        assertEquals(expectedDark, spec.darkModules.size)
        for (d in spec.darkModules) {
            assertTrue(d.x in QR_QUIET until n - QR_QUIET && d.y in QR_QUIET until n - QR_QUIET, "ink in the quiet zone at $d")
            assertEquals(d.x * spec.modulePx, d.leftPx)
            assertEquals(d.y * spec.modulePx, d.topPx)
        }
    }

    @Test
    fun `a module is a whole number of pixels, at least four`() {
        val n = 33
        val m = assertNotNull(QrMatrix.parse(n, rows(n)))
        // 280 / 33 = 8.48: must snap down to 8, never draw 8.48 px modules.
        val spec = assertNotNull(qrDrawSpec(m, maxSidePx = 280, darkTheme = true))
        assertEquals(8, spec.modulePx)
        assertEquals(264, spec.sidePx)
        // Room for less than 4 px a module: refuse rather than draw a QR no camera reads.
        assertNull(qrDrawSpec(m, maxSidePx = 4 * n - 1, darkTheme = true))
        assertEquals(4, assertNotNull(qrDrawSpec(m, maxSidePx = 4 * n, darkTheme = true)).modulePx)
    }

    @Test
    fun `the plate is white and the modules black in both themes`() {
        val n = 29
        val m = assertNotNull(QrMatrix.parse(n, rows(n)))
        for (dark in listOf(false, true)) {
            val spec = assertNotNull(qrDrawSpec(m, maxSidePx = 400, darkTheme = dark))
            assertEquals(Color.White, spec.plate, "plate, darkTheme=$dark")
            assertEquals(Color.Black, spec.ink, "ink, darkTheme=$dark")
        }
    }

    @Test
    fun `malformed rows are refused`() {
        val n = 29
        val good = rows(n)
        assertNotNull(QrMatrix.parse(n, good))
        // Not square: one row short, one row long, size that disagrees.
        assertNull(QrMatrix.parse(n, good.dropLast(1)), "one row short")
        assertNull(QrMatrix.parse(n, good.mapIndexed { i, r -> if (i == 10) r + "0" else r }), "one row long")
        assertNull(QrMatrix.parse(n + 1, good), "size disagrees with the rows")
        assertNull(QrMatrix.parse(0, emptyList()), "empty")
        // Characters other than 0/1.
        assertNull(QrMatrix.parse(n, good.mapIndexed { i, r -> if (i == 10) r.replaceRange(10, 11, "2") else r }), "a 2")
        assertNull(QrMatrix.parse(n, good.mapIndexed { i, r -> if (i == 10) r.replaceRange(10, 11, "#") else r }), "a #")
        assertNull(QrMatrix.parse(n, good.mapIndexed { i, r -> if (i == 10) r.replaceRange(10, 11, " ") else r }), "a space")
        // Ink in the quiet zone: whoever drew these did not leave the margin a scanner needs.
        assertNull(QrMatrix.parse(n, good.mapIndexed { i, r -> if (i == 0) "1" + r.drop(1) else r }), "ink at 0,0")
        assertNull(QrMatrix.parse(n, good.mapIndexed { i, r -> if (i == 15) r.dropLast(1) + "1" else r }), "ink at the right edge")
        // Too small to be a QR at all (version 1 is 21 modules before the quiet zone).
        assertNull(QrMatrix.parse(28, rows(28)), "smaller than version 1")
        // Absurdly large: no QR is bigger than version 40 (177) plus the margin.
        assertNull(QrMatrix.parse(186, rows(186)), "bigger than version 40")
        assertNotNull(QrMatrix.parse(185, rows(185)), "version 40 plus the quiet zone")
    }
}
