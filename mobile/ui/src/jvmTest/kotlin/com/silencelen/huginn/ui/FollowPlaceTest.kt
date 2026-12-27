package com.silencelen.huginn.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Following and being at the end are two things: what [Follow.atNewest] keeps apart for [Follow.relaid]. */
class FollowPlaceTest {
    private val following = Follow.State()
    private val at = Follow.Shape(width = 800, height = 600, rows = mapOf("a" to 40, "b" to 40, "z" to 80))
    private fun again(before: Follow.Shape, after: Follow.Shape, atNewest: Boolean) =
        Follow.relaid(following, before, after, canScrollFurther = true, settling = false, atNewest = atNewest)

    @Test
    fun `a bar leaves the place of somebody who follows and is not at the end`() {
        for (after in listOf(at.copy(height = 500), at.copy(height = 700), at.copy(end = 24), at.copy(width = 700))) {
            assertTrue(again(at, after, atNewest = true), "$after")
            assertFalse(again(at, after, atNewest = false), "$after")
        }
        // A row that is still laying out has nothing to do with it.
        assertTrue(Follow.relaid(following, at, at.copy(rows = at.rows + ("z" to 300)), canScrollFurther = true, settling = true, atNewest = false))
    }

    @Test
    fun `a viewport that changes has not moved its reader, and anything else tells where they are`() {
        for (was in listOf(true, false)) {
            // The bar itself put the end out of view, or into it.
            for (inView in listOf(true, false)) {
                assertEquals(was, Follow.atNewest(was, inView, at, at.copy(height = 500)))
                assertEquals(was, Follow.atNewest(was, inView, at, at.copy(end = 24)))
                // In another width every row comes out in another height.
                assertEquals(was, Follow.atNewest(was, inView, at, at.copy(width = 700, rows = at.rows.mapValues { it.value + 20 })))
                // Opened, closed or scrolled, also in the same measure as a bar.
                assertEquals(inView, Follow.atNewest(was, inView, at, at.copy(rows = at.rows + ("z" to 900))))
                assertEquals(inView, Follow.atNewest(was, inView, at, at.copy(rows = mapOf("a" to 40, "c" to 40))))
                assertEquals(inView, Follow.atNewest(was, inView, at, at.copy(height = 500, rows = at.rows + ("z" to 900))))
            }
        }
    }

    @Test
    fun `a card that opens is a row that grows, and not all of them in another width`() {
        assertTrue(Follow.opens(at, at.copy(rows = at.rows + ("b" to 41))))
        assertTrue(Follow.opens(at, at.copy(height = 300, rows = mapOf("b" to 900))))
        assertFalse(Follow.opens(at, at), "nothing happens")
        assertFalse(Follow.opens(at.copy(rows = at.rows + ("notes" to 0)), at.copy(rows = at.rows + ("notes" to 40))), "a note on what is queued")
        assertFalse(Follow.opens(at, at.copy(rows = at.rows + ("z" to 40))), "one is closed")
        assertFalse(Follow.opens(at, at.copy(height = 300, end = 24)), "a bar")
        assertFalse(Follow.opens(at, at.copy(rows = mapOf("b" to 40, "z" to 80, "new" to 40))), "a scroll, and something new")
        assertFalse(Follow.opens(at, at.copy(width = 700, rows = at.rows.mapValues { it.value + 20 })), "a narrower window")
    }
}
