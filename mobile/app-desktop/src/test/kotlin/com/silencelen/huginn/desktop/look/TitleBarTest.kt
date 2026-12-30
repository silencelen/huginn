package com.silencelen.huginn.desktop.look

import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import kotlin.test.Test
import kotlin.test.assertEquals

class TitleBarTest {
    /** A Windows that knows only the attributes in [knows], and writes down what it is told. */
    private class Windows(vararg val knows: Int) : DwmSets, User32Sets {
        val told = mutableListOf<String>()
        override fun DwmSetWindowAttribute(w: Pointer, what: Int, value: IntByReference, size: Int): Int {
            told += "$what=${value.value}/$size"
            return if (what in knows) 0 else 0x80070057.toInt()
        }
        override fun SetWindowPos(w: Pointer, after: Pointer?, x: Int, y: Int, wide: Int, tall: Int, how: Int): Boolean {
            told += "frame ${how.toString(16)}"
            return true
        }
    }

    private fun Windows.dress(dark: Boolean) = told.also { TitleBar(this, this).dress(Pointer(1), dark) }

    @Test
    fun `it is as dark as what is under it, and drawn anew`() {
        assertEquals(listOf("20=1/4", "frame 37"), Windows(20).dress(true))
        assertEquals(listOf("20=0/4", "frame 37"), Windows(20).dress(false))
    }

    @Test
    fun `a Windows before 20H1 is asked by its own number`() {
        assertEquals(listOf("20=1/4", "19=1/4", "frame 37"), Windows(19).dress(true))
    }

    @Test
    fun `a Windows that knows neither is left alone`() {
        assertEquals(listOf("20=1/4", "19=1/4"), Windows().dress(true))
    }

    @Test
    fun `the frame is drawn anew without moving, resizing, raising or waking the window`() {
        for (left in listOf(0x0001, 0x0002, 0x0004, 0x0010)) assertEquals(left, TitleBar.FRAME_ONLY and left)
    }
}
