package com.silencelen.huginn

import com.silencelen.huginn.ui.GardenShot
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is on a picture somebody takes in the garden ([GardenShot]). */
class GardenShotTest {
    private fun shot(wide: Int, tall: Int, pixel: Int, first: Int = 0, feet: Pair<Int, Int>? = null) = assertNotNull(GardenShot.of(wide, tall, pixel, first, feet))

    @Test fun `it is four by three, of whole pixels, and in the view`() {
        for (wide in listOf(320, 411, 1080, 1400, 2560)) for (tall in listOf(260, 600, 1500)) for (pixel in listOf(1, 2, 3, 5, 8)) for (feet in listOf(null, 0 to 0, wide / 2 to tall - 40, wide - 1 to tall - 1)) {
            val first = wide % pixel
            val it = shot(wide, tall, pixel, first, feet)
            assertEquals(0, (it.wide * 3 - it.tall * 4), "$it")
            assertEquals(listOf(0, 0, 0, 0), listOf(it.left - first, it.top, it.wide, it.tall).map { px -> px % pixel }, "$it of $pixel")
            assertTrue(it.left >= first && it.top >= 0 && it.left + it.wide <= wide && it.top + it.tall <= tall, "$it in $wide by $tall")
            assertTrue(it.wide <= 192 * pixel)
        }
    }

    @Test fun `the buddy is in the middle of it, with more over it than under its feet`() {
        val it = shot(1200, 700, 3, feet = 700 to 520)
        assertTrue(abs(it.left + it.wide / 2 - 700) <= 3)
        val under = it.top + it.tall - 520
        assertTrue(under in it.tall / 5..it.tall / 3, "$under of ${it.tall}")
    }

    @Test fun `at an edge of the view it is as near to the middle as that goes`() {
        assertEquals(0, shot(1200, 700, 3, feet = 10 to 520).left)
        val right = shot(1200, 700, 3, feet = 1195 to 520)
        assertEquals(1200, right.left + right.wide)
        val low = shot(1200, 700, 3, feet = 600 to 699)
        assertEquals(699, low.top + low.tall)
    }

    @Test fun `it is printed large, by whole pixels`() {
        for ((wide, pixel) in listOf(411 to 1, 1000 to 3, 1080 to 6, 2400 to 6)) {
            val it = shot(wide, 1200, pixel)
            assertTrue(it.wide * it.times >= GardenShot.PRINTED && it.wide * (it.times - 1) < GardenShot.PRINTED, "$it")
        }
    }

    /** Somebody else's place, from the first of the land's columns and rows to after the last, in a view of [pixel] of its own for each. */
    private fun with(columns: IntRange, rows: IntRange, pixel: Int, first: Int = 0) =
        GardenShot.With(first + columns.first * pixel, rows.first * pixel, first + (columns.last + 1) * pixel, (rows.last + 1) * pixel)

    @Test fun `with somebody else there it is three by four and both of them are on it whole`() {
        // On a phone, in a window, and in one that is no higher than it has to be.
        for ((wide, tall, pixel) in listOf(Triple(1080, 1680, 5), Triple(1300, 760, 3), Triple(900, 380, 2))) for (side in listOf(-1, 1)) {
            val columns = wide / pixel
            val x = columns / 2
            val rows = tall / pixel
            val other = if (side > 0) x + 2..x + 85 else x - 85..x - 2
            // The buddy stands at the row before the last but ten of them, and the other one over it as high as that is on a roof.
            val it = assertNotNull(GardenShot.of(wide, tall, pixel, 0, x * pixel to (rows - 12) * pixel, with(other, rows - 183..rows - 107, pixel)))
            assertEquals(0, it.wide * 4 - it.tall * 3, "$it")
            assertEquals(listOf(0, 0, 0, 0), listOf(it.left, it.top, it.wide, it.tall).map { px -> px % pixel })
            assertTrue(it.left >= 0 && it.top >= 0 && it.left + it.wide <= wide && it.top + it.tall <= tall, "$it in $wide by $tall")
            assertTrue(it.left <= (other.first) * pixel && it.left + it.wide >= (other.last + 1) * pixel, "$it: all of the other one")
            assertTrue(it.top <= (rows - 183) * pixel && it.top + it.tall >= (rows - 12) * pixel, "$it: from its head to the buddy's feet")
            assertTrue(it.left <= (x - 16) * pixel && it.left + it.wide >= (x + 16) * pixel, "$it: and all of the buddy")
            assertTrue(it.wide * it.times >= GardenShot.PRINTED && it.wide * (it.times - 1) < GardenShot.PRINTED, "$it")
        }
    }

    @Test fun `where the two do not go on one it is the usual one`() {
        val usual = shot(1300, 760, 3, feet = 300 to 700)
        // They are too far from each other, and that one is higher up than any picture is tall.
        assertEquals(usual, GardenShot.of(1300, 760, 3, 0, 300 to 700, with(300..380, 60..140, 3)))
        assertEquals(usual, GardenShot.of(1300, 760, 3, 0, 300 to 700, with(100..180, 5..60, 3)))
        assertNull(GardenShot.of(8, 700, 3, 0, null, with(0..1, 0..3, 3)))
    }

    @Test fun `without the buddy it is the other one that is on it`() {
        val it = assertNotNull(GardenShot.of(1300, 760, 3, 1, null, with(300..383, 60..136, 3, first = 1)))
        assertEquals(1, it.left % 3)
        assertTrue(it.left <= 1 + 300 * 3 && it.left + it.wide >= 1 + 384 * 3 && it.top <= 60 * 3 && it.top + it.tall >= 137 * 3, "$it")
    }

    @Test fun `where there is no room there is none`() {
        assertNull(GardenShot.of(0, 0, 3, 0, null))
        assertNull(GardenShot.of(9, 700, 3, 0, null))
        assertNull(GardenShot.of(700, 5, 3, 0, null))
        assertNull(GardenShot.of(700, 700, 0, 0, null))
    }
}
