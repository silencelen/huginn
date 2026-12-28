package com.silencelen.huginn

import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.BUDDY_SIZE_MAX
import com.silencelen.huginn.ui.BUDDY_STEP_MIN_MS
import com.silencelen.huginn.ui.BuddyCut
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.ui.cut
import com.silencelen.huginn.ui.magnified
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.steps
import com.silencelen.huginn.ui.still
import com.silencelen.huginn.ui.under
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A sheet as the daemon sends it, and the same sheet damaged: a picture is painted or skipped, never a crash. */
class BuddyPicturesTest {
    private val red = 0xFFCC2200.toInt()
    private val dark = 0xFF101010.toInt()

    private val sheet = BuddySheet(
        key = "k", size = 3, palette = mapOf("r" to "#cc2200", "K" to "#101010"),
        frames = listOf(listOf(".r.", "rKr", "..."), listOf("...", ".r.", "K.K")),
        clips = mapOf("now" to listOf(listOf(0.0, 560.0), listOf(1.0, 120.0, 0.0, -2.0))),
    )

    @Test
    fun `a step is a picture for a while, moved when it says so`() {
        assertEquals(listOf(BuddyStep(0, 560), BuddyStep(1, 120, 0, -2)), sheet.steps("now"))
        assertEquals(emptyList(), sheet.steps("dancing"))
    }

    @Test
    fun `letters become colours and a dot is see-through`() {
        assertContentEquals(intArrayOf(0, red, 0, red, dark, red, 0, 0, 0), sheet.pixels(0))
    }

    @Test
    fun `a letter can be any there is, and one that has no colour is see-through`() {
        val far = sheet.copy(palette = mapOf("r" to "#cc2200", "\u4e01" to "#101010", "rr" to "#ffffff"), frames = listOf(listOf("r\u4e01r", "\u4e02~\uffff", "K")))
        assertContentEquals(intArrayOf(red, dark, red, 0, 0, 0, 0, 0, 0), far.pixels(0))
        assertContentEquals(IntArray(9), far.copy(palette = emptyMap()).pixels(0))
    }

    @Test
    fun `a step that cannot be shown is left out, and none is shorter than the shortest`() {
        val odd = sheet.copy(
            clips = mapOf(
                "now" to listOf(
                    listOf(7.0, 100.0), listOf(-1.0, 100.0), listOf(1.0), emptyList(), listOf(0.0, Double.NaN),
                    listOf(1.0, 0.0), listOf(0.0, -5.0), listOf(0.0, 1e12, 999.0, -999.0),
                ),
            ),
        )
        assertEquals(
            listOf(BuddyStep(1, BUDDY_STEP_MIN_MS), BuddyStep(0, BUDDY_STEP_MIN_MS), BuddyStep(0, 60_000, BUDDY_SIZE_MAX, -BUDDY_SIZE_MAX)),
            odd.steps("now"),
        )
    }

    @Test
    fun `a damaged picture is see-through where it is damaged`() {
        val odd = sheet.copy(palette = mapOf("r" to "#cc2200", "K" to "black", "rr" to "#ffffff"), frames = listOf(listOf("r", "KKKKKKKK", "rrrr", "rrr")))
        assertContentEquals(intArrayOf(red, 0, 0, 0, 0, 0, red, red, red), odd.pixels(0))
        assertContentEquals(IntArray(9), odd.pixels(4))
        assertContentEquals(IntArray(9), odd.pixels(-1))
        for (bad in listOf("#12345", "#1234567", "cc2200", "#-12345", "#gg0000", "")) {
            assertContentEquals(IntArray(9), sheet.copy(palette = mapOf("r" to bad)).pixels(0), bad)
        }
    }

    @Test
    fun `nothing to paint is said, not found out while painting`() {
        assertTrue(sheet.paintable())
        assertFalse(sheet.copy(frames = emptyList()).paintable())
        assertFalse(sheet.copy(size = 0).paintable())
        assertFalse(sheet.copy(size = 100_000).paintable())
    }

    /** As large as the daemon's, and as empty as can be: sky over grass. */
    private val meadow = BuddyMeadow(
        key = "m", wide = 260, tall = 96, turf = 61, stand = 110, ground = "#7dbf62", ink = "#12301c", shade = "#5f9a4a",
        palette = mapOf("s" to "#8ed0f0", "g" to "#7dbf62"), rows = List(96) { if (it < 61) "s".repeat(260) else "g".repeat(260) },
    )

    @Test
    fun `of a meadow a client shows its middle, with the buddy in it wherever that is narrow`() {
        // A page as wide as a phone, all of the meadow's height.
        assertEquals(BuddyCut(left = 61, top = 0, wide = 137, tall = 96, x = 49, y = 84), meadow.cut(137, 96, under = 23, below = 12))
        // A small square: its middle would leave half of the buddy out.
        assertEquals(BuddyCut(left = 82, top = 31, wide = 60, tall = 60, x = 28, y = 42), meadow.cut(60, 60, under = 12, below = 18))
        // Larger than there is, and next to nothing.
        assertEquals(BuddyCut(0, 0, 260, 96, 110, 84), meadow.cut(1000, 1000, under = 23, below = 12))
        assertEquals(BuddyCut(110, 73, 1, 1, 0, 0), meadow.cut(0, 0, under = 12, below = 1))
        // Around the buddy instead, and as wide as that asks for.
        assertEquals(BuddyCut(left = 80, top = 31, wide = 60, tall = 60, x = 30, y = 42), meadow.cut(60, 60, under = 12, below = 18, onIt = true))
        assertEquals(BuddyCut(left = 50, top = 45, wide = 120, tall = 40, x = 60, y = 28), meadow.cut(120, 40, under = 12, below = 12, onIt = true))
        assertEquals(BuddyCut(-390, 0, 1000, 96, 500, 73), meadow.cut(1000, 1000, under = 12, below = 18, onIt = true))
        // One that is drawn another way some day: the buddy is in the picture all the same.
        for (stand in listOf(0, 5, 259)) for (turf in listOf(0, 95)) for (wide in listOf(1, 60, 260)) {
            val c = meadow.copy(stand = stand, turf = turf).cut(wide, 40, under = 23, below = 12)
            assertTrue(c.x in 0 until c.wide && c.y in 0 until c.tall, "$stand $turf $wide: $c")
            assertTrue(c.left in 0..260 - c.wide && c.top in 0..96 - c.tall, "$stand $turf $wide: $c")
        }
    }

    @Test
    fun `a still of it has the buddy standing on its shade, and holds against a damaged one`() {
        val cut = BuddyCut(left = 100, top = 50, wide = 30, tall = 20, x = 10, y = 15)
        val art = meadow.still(cut, sheet, "now")
        fun at(x: Int, y: Int) = art[y * 30 + x]
        val (sky, grass, shade) = listOf(0xFF8ED0F0.toInt(), 0xFF7DBF62.toInt(), 0xFF5F9A4A.toInt())
        assertEquals(sky, at(0, 10))
        assertEquals(grass, at(0, 11))
        // Its picture is 3 by 3 and stands on its last row but one: rows 13 and 14, columns 9 to 11.
        assertEquals(listOf(grass, red, grass), listOf(at(9, 13), at(10, 13), at(11, 13)))
        assertEquals(listOf(red, dark, red), listOf(at(9, 14), at(10, 14), at(11, 14)))
        assertEquals(listOf(shade, shade), listOf(at(0, 14), at(19, 14)), "its shade is wider than it is")
        assertEquals(grass, at(20, 14))
        assertEquals(listOf(grass, shade, shade, grass), listOf(at(1, 15), at(2, 15), at(17, 15), at(18, 15)))
        // Nobody in it, no such clip, no colour for the shade, or only half of the meadow: a picture all the same.
        val empty = meadow.still(cut, null, "now")
        assertFalse(empty.any { it == shade || it == red })
        assertContentEquals(empty, meadow.still(cut, sheet, "dancing"))
        assertTrue(meadow.copy(shade = "green").still(cut, sheet, "now").let { a -> a.none { it == shade } && a.any { it == red } })
        assertEquals(0, meadow.copy(rows = listOf("s")).still(cut, null, "now")[0])
        assertFalse(meadow.copy(stand = 260).paintable())
        assertFalse(meadow.copy(wide = 100_000).paintable())
        assertFalse(meadow.copy(rows = emptyList()).paintable())
        assertFalse(BuddyMeadow().paintable())
        assertTrue(meadow.paintable())
    }

    @Test
    fun `looking to the right it is the other way round, and stands where it stood`() {
        val cut = BuddyCut(left = 100, top = 50, wide = 30, tall = 20, x = 10, y = 15)
        // One that is not the same from both sides: a red column at its left.
        val one = BuddySheet(key = "k", size = 3, palette = mapOf("r" to "#ff0000"), frames = listOf(List(3) { "r.." }), clips = mapOf("now" to listOf(listOf(0.0, 100.0)), "leans" to listOf(listOf(0.0, 100.0, 1.0, 0.0))), foot = listOf(1, 2))
        fun columns(clip: String, right: Boolean) = meadow.still(cut, one, clip, mirrored = right).withIndex().filter { it.value == 0xFFFF0000.toInt() }.map { it.index % 30 }.toSet()
        assertEquals(setOf(9) to setOf(11), columns("now", false) to columns("now", true))
        assertEquals(setOf(10) to setOf(10), columns("leans", false) to columns("leans", true), "and moved the other way as well")
    }

    @Test
    fun `where the server says how far down it stands, that is so`() {
        assertEquals(23, BuddyMeadow(turf = 115, feet = 138).under)
        assertNull(BuddyMeadow(turf = 115).under)
    }

    @Test
    fun `a still that is wider than the meadow goes on beyond its sides as in a mirror`() {
        // Four columns, one of each colour.
        val small = BuddyMeadow(
            wide = 4, tall = 2, turf = 1, stand = 1, ground = "#000004", shade = "#5f9a4a",
            palette = mapOf("a" to "#000001", "b" to "#000002", "c" to "#000003", "d" to "#000004"), rows = List(2) { "abcd" },
        )
        val cut = small.cut(17, 1, under = 0, below = 1, onIt = true)
        assertEquals(BuddyCut(left = -7, top = 1, wide = 17, tall = 1, x = 8, y = 0), cut)
        assertEquals("bcddcba" + "abcd" + "dcbaab", small.still(cut, null, "now").joinToString("") { "abcd"[(it and 0xFF) - 1].toString() })
    }

    @Test
    fun `a picture is made larger by whole pixels, with its foot at the foot of the screen's part`() {
        val (a, b, c, d) = listOf(1, 2, 3, 4)
        assertContentEquals(
            intArrayOf(
                a, a, b,
                c, c, d,
                c, c, d,
            ),
            magnified(intArrayOf(a, b, c, d), across = 2, pixel = 2, wide = 3, tall = 3),
        )
        // More screen than picture: its last column goes on, and so does its first row above it.
        assertContentEquals(intArrayOf(a, b, b, a, b, b, c, d, d), magnified(intArrayOf(a, b, c, d), across = 2, pixel = 1, wide = 3, tall = 3))
    }

    @Test
    fun `a picture pixel is a whole number of screen pixels at every display scale`() {
        assertEquals(3, buddyPixel(96f, 32))
        assertEquals(4, buddyPixel(96f * 1.25f, 32))   // 3.75
        assertEquals(4, buddyPixel(96f * 1.5f, 32))    // 4.5: the smaller one, which fits
        assertEquals(6, buddyPixel(96f * 2f, 32))
        assertEquals(1, buddyPixel(0f, 32))
        assertEquals(1, buddyPixel(Float.NaN, 32))
        assertEquals(1, buddyPixel(96f, 0))
    }

    @Test
    fun `each step of a clip can be the still, and one that it does not have is nobody`() {
        val meadow = BuddyMeadow(key = "m", wide = 60, tall = 50, turf = 30, stand = 30, ground = "#00ff00", ink = "#000000", shade = "", palette = mapOf("g" to "#00ff00"), rows = List(50) { "g".repeat(60) })
        val sheet = BuddySheet(
            key = "s", size = 4, palette = mapOf("a" to "#111111", "b" to "#222222"), frames = listOf(listOf("aa", "aa"), listOf("bb", "bb")),
            clips = mapOf("petted" to listOf(listOf(0.0, 100.0), listOf(1.0, 100.0, 1.0, -2.0))),
        )
        val cut = meadow.cut(20, 20, under = 5, below = 3)
        fun inks(step: Int) = meadow.still(cut, sheet, "petted", step = step).withIndex().filter { it.value != argbOf("#00ff00") }
        assertEquals(setOf(argbOf("#111111")), inks(0).map { it.value }.toSet())
        assertEquals(setOf(argbOf("#222222")), inks(1).map { it.value }.toSet())
        assertEquals(inks(0).map { it.index + 1 - 2 * 20 }, inks(1).map { it.index }, "with its move")
        assertEquals(emptyList(), inks(2))
        assertEquals(emptyList(), inks(-1))
    }
}
