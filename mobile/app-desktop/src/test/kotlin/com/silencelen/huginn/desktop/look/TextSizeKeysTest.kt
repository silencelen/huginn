package com.silencelen.huginn.desktop.look

import androidx.compose.ui.input.key.Key
import com.silencelen.huginn.desktop.ui.SHORTCUT_HELP
import com.silencelen.huginn.desktop.ui.Shortcut
import com.silencelen.huginn.desktop.ui.keyName
import com.silencelen.huginn.desktop.ui.match
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ctrl +, Ctrl - and Ctrl 0 on the keyboards people have. */
class TextSizeKeysTest {

    private fun press(key: Key, char: Char = '\uFFFF', ctrl: Boolean = true, shift: Boolean = false, alt: Boolean = false, typing: Boolean = false): Shortcut? =
        keyName(key, char.code)?.let { match(ctrl, shift, alt, it, typing) }

    @Test
    fun `larger, wherever the plus is`() {
        assertEquals(Shortcut.TEXT_LARGER, press(Key.Equals, '='), "an American keyboard, without Shift")
        assertEquals(Shortcut.TEXT_LARGER, press(Key.Equals, '+', shift = true), "and with it")
        assertEquals(Shortcut.TEXT_LARGER, press(Key.Plus, '+'), "a German one")
        assertEquals(Shortcut.TEXT_LARGER, press(Key.NumPadAdd, '+'))
    }

    @Test
    fun `smaller, and back`() {
        assertEquals(Shortcut.TEXT_SMALLER, press(Key.Minus, '-'))
        assertEquals(Shortcut.TEXT_SMALLER, press(Key.NumPadSubtract, '-'))
        assertEquals(Shortcut.TEXT_SMALLER, press(Key.Six, '-'), "a French one has it on the 6")
        assertEquals(Shortcut.TEXT_USUAL, press(Key.Zero, '0'))
        assertEquals(Shortcut.TEXT_USUAL, press(Key.NumPad0, '0'))
    }

    /** The size is no word of what somebody writes: these work in the middle of a sentence, where Ctrl 1 does not. */
    @Test
    fun `in a text field as well`() {
        assertEquals(Shortcut.TEXT_LARGER, press(Key.Plus, '+', typing = true))
        assertEquals(Shortcut.TEXT_USUAL, press(Key.Zero, '0', typing = true))
        assertNull(press(Key.One, '1', typing = true))
    }

    /** AltGr is Ctrl and Alt together on Windows: ~ is AltGr + on a German keyboard, } is AltGr 0. */
    @Test
    fun `what AltGr types is typed`() {
        assertNull(press(Key.Plus, '~', alt = true))
        assertNull(press(Key.Zero, '}', alt = true))
        assertNull(press(Key.Minus, '\\', alt = true))
    }

    @Test
    fun `without Ctrl they are signs, and the other chords are what they were`() {
        assertNull(press(Key.Plus, '+', ctrl = false))
        assertNull(press(Key.Minus, '-', ctrl = false))
        assertNull(press(Key.Zero, '0', ctrl = false))
        assertEquals(Shortcut.VIEW_CHATS, press(Key.One, '1'))
        assertEquals(Shortcut.PALETTE, press(Key.K, '\u000B'))
    }

    @Test
    fun `the list of keys has them`() {
        assertTrue(SHORTCUT_HELP.any { it.first == "Ctrl + / -" } && SHORTCUT_HELP.any { it.first == "Ctrl 0" })
    }
}
