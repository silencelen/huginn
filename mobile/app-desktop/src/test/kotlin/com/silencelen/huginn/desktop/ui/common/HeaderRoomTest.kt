package com.silencelen.huginn.desktop.ui.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What stays in the line over a conversation and what goes into its menu. */
class HeaderRoomTest {
    private fun stay(room: Int, widths: List<Int>, ranks: List<Int>, always: Boolean = true) = HeaderRoom.stay(room, name = 100, widths, ranks, menu = 40, menuAlways = always)

    @Test
    fun `with room for all of it all of it stays`() = assertEquals(setOf(0, 1, 2), stay(340, listOf(50, 50, 100), listOf(3, 2, 0)))

    @Test
    fun `the highest rank goes first and rank none never goes`() {
        assertEquals(setOf(1, 2), stay(339, listOf(50, 50, 100), listOf(3, 2, 0)))
        assertEquals(setOf(2), stay(289, listOf(50, 50, 100), listOf(3, 2, 0)))
        assertEquals(setOf(2), stay(10, listOf(50, 50, 100), listOf(3, 2, 0)))
    }

    @Test
    fun `a menu that comes only with the first piece that goes needs a place of its own`() {
        assertEquals(setOf(0, 1), stay(200, listOf(50, 50), listOf(1, 2), always = false))
        // One less, and the one that goes leaves room for the menu.
        assertEquals(setOf(0), stay(199, listOf(50, 50), listOf(1, 2), always = false))
        // Where it does not, the next one goes as well.
        assertEquals(setOf(), stay(189, listOf(50, 50), listOf(1, 2), always = false))
    }

    @Test
    fun `what draws nothing takes no place and never goes`() = assertEquals(setOf(1), stay(200, listOf(0, 50), listOf(9, 1)))

    @Test
    fun `wider never shows less`() {
        val widths = listOf(70, 90, 40, 120, 60, 80); val ranks = listOf(2, 3, 4, 0, 1, 9)
        for (always in listOf(true, false)) (0..700).map { stay(it, widths, ranks, always) }.zipWithNext { a, b -> assertTrue(b.containsAll(a), "$a then $b") }
    }
}
