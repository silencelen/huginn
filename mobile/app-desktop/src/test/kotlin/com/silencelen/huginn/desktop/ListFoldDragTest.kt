package com.silencelen.huginn.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The sessions list folds by the width it is DRAWN at, so a drag never folds it under the pointer. */
class ListFoldDragTest {
    @Test
    fun `widening the list by dragging must not fold it mid-drag`() {
        val window = 900f
        assertFalse(Responsive.compact(window, 320f), "precondition: 900 holds the default list")
        var p = 320f
        while (p <= Splitter.MAX) {
            assertFalse(Responsive.compact(window, p), "persisted $p folds a 900 dp window")
            p += 10f
        }
    }

    @Test
    fun `a persisted wide list does not fold a window that draws it narrower`() {
        // 1000 draws a persisted 560 at 420, which leaves a 528 dp conversation
        assertFalse(Responsive.compact(1000f, 560f))
    }

    @Test
    fun `the fold threshold is the single crossing of the drawn width`() {
        for (p in listOf(220f, 320f, 400f, 560f)) {
            var was = true
            var crossings = 0
            var w = 300f
            while (w <= 1600f) {
                val now = Responsive.compact(w, p)
                if (was != now) crossings++
                // compact exactly when the drawn list leaves the conversation too little room
                if (w >= Responsive.COMPACT_BELOW_DP) {
                    val room = w - Responsive.RAIL_DP - Responsive.listWidth(p, w)
                    assertEquals(room < Responsive.MIN_CONVERSATION_DP, now, "p=$p w=$w")
                }
                was = now
                w += 1f
            }
            assertEquals(1, crossings, "p=$p")
            assertTrue(Responsive.compact(300f, p))
        }
    }
}
