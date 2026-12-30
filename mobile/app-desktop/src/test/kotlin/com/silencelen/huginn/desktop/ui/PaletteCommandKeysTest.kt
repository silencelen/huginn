package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Compose's text field does what an arrow, Ctrl A or Ctrl V says to its text as it was DRAWN last. Letters that came since were gone, and in
 * Ctrl K, where each of them draws a whole list anew, a drawing may take a quarter of a second.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class PaletteCommandKeysTest {
    private val at = ServedWindow()
    private fun WindowRig.fast(key: Key, letter: Char? = null, ctrl: Boolean = false) = at.key(this, key, letter, ctrl, drawn = 0)
    private fun WindowRig.fast(words: String) = words.forEach { fast(Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.code)), it) }
    private fun WindowRig.field() = test.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { n -> n.config.takeIf { SemanticsProperties.EditableText in it }?.get(SemanticsProperties.EditableText)?.text }.lastOrNull()
    private fun WindowRig.opened() { fast(Key.K, ctrl = true); frames(20); assertTrue(at.keys.palette.value); assertEquals("", field()) }

    @Test
    fun `Ctrl A straight after the last letter takes no letter away`() = at.open {
        opened(); fast("the qu"); frames(3); fast("ick fox"); fast(Key.A, ctrl = true); frames(10)
        assertEquals("the quick fox", field())
    }

    @Test
    fun `an arrow, Home and End straight after a letter go from where it is now`() = at.open {
        opened(); fast("orch"); frames(3); fast("ard"); fast(Key.DirectionLeft); fast(Key.DirectionLeft); fast("x"); frames(20)
        assertEquals("orchaxrd", field())
        fast("y"); fast(Key.MoveHome); fast("a"); fast(Key.MoveEnd); fast("z"); frames(30)
        assertEquals("aorchaxyrdz", field())
    }

    @Test
    fun `what is typed straight after Ctrl A stands in its place, and Backspace takes all`() = at.open {
        opened(); fast("orch"); fast(Key.A, ctrl = true); fast("mead"); frames(20); assertEquals("mead", field())
        fast("ow"); fast(Key.A, ctrl = true); fast(Key.Backspace); frames(20); assertEquals("", field())
    }

    @Test
    fun `what is cut straight after a letter goes with that letter, and the next one is alone`() = at.open {
        opened(); fast("or"); frames(3); fast("ch"); fast(Key.A, ctrl = true); fast(Key.X, ctrl = true); fast("s"); frames(30)
        assertEquals("s", field())
    }

    @Test
    fun `Enter, Escape and the lines come after what was before them`() = at.open {
        opened(); fast("rchard"); fast(Key.MoveHome); fast("o"); fast(Key.Enter); frames(30)
        assertTrue(!at.keys.palette.value); assertEquals("orchard", store.sessionName.value)
        opened(); fast("mead"); fast(Key.DirectionLeft); fast(Key.Escape); frames(30)
        assertTrue(!at.keys.palette.value); assertEquals("orchard", store.sessionName.value)
        // And as it opens: all of it before there is a field.
        fast(Key.K, ctrl = true); fast("eadow"); fast(Key.MoveHome); fast("m"); fast(Key.DirectionRight); fast("x"); frames(40)
        assertEquals("mexadow", field())
    }

    @Test
    fun `an arrow held down stops when it is let go, and Backspace held down takes a letter each time`() = at.open {
        fun WindowRig.goes(key: Key, type: KeyEventType) = test.runOnUiThread { at.goes(this, KeyEvent(key, type)) }
        opened(); fast("orchard-with-a-long-name"); repeat(40) { goes(Key.DirectionLeft, KeyEventType.KeyDown) }; goes(Key.DirectionLeft, KeyEventType.KeyUp); fast("x"); frames(20)
        val now = field()!!; assertTrue(now.indexOf('x') > 18, now)
        fast(Key.A, ctrl = true); frames(5); fast("orchard"); fast(Key.Backspace); frames(10); assertEquals("orchar", field())
        // With its sign, as from a real keyboard, and in one drawing.
        repeat(3) { fast(Key.Backspace, '\b') }; frames(1); assertEquals("orc", field())
    }
}
