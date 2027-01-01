package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import com.silencelen.huginn.desktop.View
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Ctrl K is closed, and the next keys come before the window has been drawn without it: they are for what is behind it. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeysAfterPaletteTest {
    private val at = ServedWindow()
    /** As fast as nobody types: nothing is drawn before the next key. */
    private fun WindowRig.fast(key: Key, letter: Char? = null, ctrl: Boolean = false) = at.key(this, key, letter, ctrl, drawn = 0)
    private fun WindowRig.fast(words: String) = words.forEach { fast(Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.code)), it) }
    private fun WindowRig.field() = test.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { n -> n.config.takeIf { SemanticsProperties.EditableText in it }?.get(SemanticsProperties.EditableText)?.text }.lastOrNull()

    @Test
    fun `a page that is asked for right after Ctrl K has closed comes`() {
        for (closes in listOf("Escape", "Ctrl K")) at.open(View.CHATS) {
            at.finds(this, "orch"); assertTrue(at.keys.palette.value)
            if (closes == "Escape") fast(Key.Escape) else fast(Key.K, ctrl = true)
            fast(Key.Two, '2', ctrl = true); frames(20)
            assertEquals(View.SESSIONS, store.view.value, closes); assertTrue(!at.keys.palette.value)
        }
    }

    @Test
    fun `and so does one after the sheet of keys, and one after a line that was taken`() = at.open(View.CHATS) {
        at.key(this, Key.F1); assertTrue(at.keys.cheats.value)
        fast(Key.Escape); fast(Key.Two, '2', ctrl = true); frames(20)
        assertEquals(View.SESSIONS, store.view.value)
        at.finds(this, "meadow"); fast(Key.Enter); fast(Key.One, '1', ctrl = true); frames(20)
        assertEquals("meadow", store.sessionName.value); assertEquals(View.CHATS, store.view.value)
    }

    @Test
    fun `what is typed on after it is in the message box, all of it, and in no other`() = at.open {
        test.runOnUiThread { store.openSession("orchard") }; frames(30)
        fast("water "); frames(6); at.finds(this, "mea"); fast(Key.Escape); fast("the pears"); frames(20)
        assertEquals("water the pears", field()); assertEquals(mapOf("sess:orchard" to "water the pears"), store.drafts.drafts.value)
    }

    /** As where the server's answer opens a page, which has what waits done first: that is in the middle of a round of Compose's. */
    @Test
    fun `and all of it is done where somebody asks for it in the middle of a round`() {
        var asks: () -> Unit = {}
        at.chooser = { LaunchedEffect(Unit) { while (true) { withFrameNanos { }; asks() } } }
        at.open {
            test.runOnUiThread { store.openSession("orchard") }; frames(30)
            at.presses(this, hasContentDescription("Attach files")); at.presses(this, hasSetTextAction()); asks = { store.keyboard.drawn.settles() }
            fun after(keys: () -> Unit) { at.finds(this, "mea"); fast(Key.Escape); keys(); frames(20) }
            repeat(3) { after { fast("pears ") } }; assertEquals("pears ".repeat(3), field())
            after { fast(Key.MoveHome); fast("red ") }; assertEquals("red " + "pears ".repeat(3), field())
            after { repeat(6) { fast(Key.Backspace) }; fast("s") }; assertEquals("s" + "pears ".repeat(3), field())
            after { fast(Key.Enter) }; assertEquals("", field()); assertEquals(1, at.did(this).count { "/keys" in it })
            after { fast(Key.One, '1', ctrl = true) }; assertEquals(View.CHATS, store.view.value)
        }
    }

    @Test
    fun `Ctrl K again right after it opens it again, with what is typed then`() = at.open {
        at.finds(this, "mea"); fast(Key.Escape); fast(Key.K, ctrl = true); fast("orch"); frames(20)
        assertTrue(at.keys.palette.value); assertEquals("orch", field())
        fast(Key.Escape); frames(20); assertTrue(!at.keys.palette.value)
        // And once more in the middle: closed, opened, closed, and then a page.
        at.finds(this, "mea"); fast(Key.Escape); fast(Key.K, ctrl = true); fast(Key.Escape); fast(Key.One, '1', ctrl = true); frames(30)
        assertTrue(!at.keys.palette.value); assertEquals(View.CHATS, store.view.value)
    }

    @Test
    fun `it can be closed before it is there, but not before a line that was taken`() = at.open(View.CHATS) {
        fast(Key.K, ctrl = true); fast("orch"); fast(Key.Escape); fast(Key.Two, '2', ctrl = true); frames(30)
        assertTrue(!at.keys.palette.value); assertEquals(View.SESSIONS, store.view.value); assertEquals(null, store.sessionName.value)
        fast(Key.K, ctrl = true); fast("meadow"); fast(Key.Enter); fast("water"); frames(30)
        assertEquals("meadow", store.sessionName.value); assertEquals("water", field())
        // In the drawings in which it comes, whichever it is.
        for (n in 0..8) {
            test.runOnUiThread { store.openView(View.SESSIONS) }; frames(20)
            fast(Key.K, ctrl = true); frames(n); fast("orch"); fast(Key.Escape); fast(Key.One, '1', ctrl = true); frames(30)
            assertTrue(!at.keys.palette.value, "after $n"); assertEquals(View.CHATS, store.view.value, "after $n")
        }
    }

    @Test
    fun `the key that closes it does nothing to what is behind it`() = at.open {
        test.runOnUiThread { store.openSession("orchard") }; frames(30)
        at.finds(this, "mea"); fast(Key.Escape); frames(20)
        // Escape once more would leave the session.
        assertEquals("orchard", store.sessionName.value)
        at.finds(this, "mea"); fast(Key.K, ctrl = true); frames(20)
        assertTrue(!at.keys.palette.value); assertTrue(store.drafts.drafts.value.isEmpty()); assertEquals(emptyList(), at.did(this))
        // One chat, and not none and not two.
        at.asked.clear(); at.finds(this, "mea"); fast(Key.Escape); fast(Key.N, ctrl = true); frames(20)
        for (n in 1..100) { if (at.asked.any { it.startsWith("POST /v1/chats") }) break; frames(2); Thread.sleep(10) }
        assertEquals(1, at.asked.count { it.startsWith("POST /v1/chats") }, "${at.asked}")
    }

    @Test
    fun `Escape held down closes it and nothing more, and pressed twice it goes back as well`() = at.open {
        fun WindowRig.down(key: Key) = test.runOnUiThread { at.goes(this, androidx.compose.ui.input.key.KeyEvent(key, androidx.compose.ui.input.key.KeyEventType.KeyDown)) }
        test.runOnUiThread { store.openSession("orchard") }; frames(30)
        at.finds(this, "mea"); repeat(4) { down(Key.Escape) }; frames(20)
        assertEquals("orchard", store.sessionName.value); assertTrue(!at.keys.palette.value)
        fast(Key.Escape); frames(20); test.runOnUiThread { store.openSession("orchard") }; frames(30)
        at.finds(this, "mea"); fast(Key.Escape); fast(Key.Escape); frames(20)
        assertEquals(null, store.sessionName.value)
    }

    @Test
    fun `if something else is in front and stays there, the keys are not kept for ever`() = at.open(View.CHATS) {
        val other = Any(); val front = store.open.front
        test.runOnUiThread { store.open.front = { other }; at.keys.closes(); store.open.looked() }
        fast(Key.Two, '2', ctrl = true); frames(5); assertEquals(View.CHATS, store.view.value)
        Thread.sleep(2_100); fast(Key.Three, '3', ctrl = true); frames(5)
        assertEquals(View.STATUS, store.view.value)
        test.runOnUiThread { store.open.front = front }
    }
}
