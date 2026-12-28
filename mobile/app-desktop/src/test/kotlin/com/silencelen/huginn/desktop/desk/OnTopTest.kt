package com.silencelen.huginn.desktop.desk

import com.sun.jna.Pointer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The buddy's windows are over all others and take the keyboard from none of them. */
class OnTopTest {
    @Test
    fun `it is put over all others, and nothing else happens to it or to them`() {
        val asked = mutableListOf<List<Any>>()
        putOnTop(Pointer(7), object : User32Puts {
            override fun SetWindowPos(w: Pointer, after: Pointer, x: Int, y: Int, wide: Int, tall: Int, how: Int): Boolean {
                asked += listOf(Pointer.nativeValue(w), Pointer.nativeValue(after), how)
                return true
            }
        })
        // Over those that are over the others, where it is, as large as it is, not made the one in use, and without what it belongs to.
        assertEquals(listOf(listOf<Any>(7L, -1L, 0x0002 or 0x0001 or 0x0010 or 0x0200)), asked)
    }

    @Test
    fun `none of them can have the keyboard, or is put on top by the way that asks for it`() {
        for ((file, focus) in listOf("DeskFigure" to "isAutoRequestFocus = false", "DeskMenu" to "isAutoRequestFocus = !DeskBuddy.WINDOWS", "DeskTell" to "isAutoRequestFocus = !DeskBuddy.WINDOWS")) {
            val source = File("src/main/kotlin/com/silencelen/huginn/desktop/desk/$file.kt").readText()
            for (must in listOf("focusableWindowState = false", focus, "stayOnTop()")) assertTrue(must in source, "$file lacks $must")
            assertFalse("AlwaysOnTop" in source, file)
        }
    }
}
