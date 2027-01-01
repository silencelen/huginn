package com.silencelen.huginn.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/** Messages that come back one after the other were sent in that order, and are read in it. */
class CameBackInTurnTest {
    @Test
    fun `one stands behind what was sent before it, and in front of what was typed since`() {
        assertEquals("a\n\nb", BoxText.cameBack("b", "a", before = "a"))
        assertEquals("a\n\nb\n\nc", BoxText.cameBack("b", "a\n\nc", before = "a"))
        assertEquals("a\nb\nc", BoxText.cameBack("b\n", "a\nc", before = "a\n"))
        assertEquals("a \nb\n\nc", BoxText.cameBack("b", "a \nc", before = "a "))
        assertEquals("a\n\nc", BoxText.cameBack("", "a\n\nc", before = "a"), "a picture alone has no words")
        assertEquals("a", BoxText.cameBack("", "a", before = "a"))
    }

    @Test
    fun `where that one is not there any more as it was, it stands in front of everything`() {
        assertEquals("b\n\na and more", BoxText.cameBack("b", "a and more", before = "a"))
        assertEquals("b\n\nc", BoxText.cameBack("b", "c", before = "a"))
        assertEquals("b", BoxText.cameBack("b", "", before = "a"))
    }
}
