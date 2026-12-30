package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.ui.system.takesKeyboard
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Whatever is typed says the same however fast it is typed: each key is for what stands there by then, in every field of the window. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class LettersFirstTest {
    private class Press(val key: Key, val letter: Char? = null, val ctrl: Boolean = false, val shift: Boolean = false) {
        override fun toString() = letter?.toString() ?: "<${if (ctrl) "Ctrl " else ""}${if (shift) "Shift " else ""}${key.toString().removePrefix("Key: ")}>"
    }
    private fun words(w: String) = w.map { Press(Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.lowercaseChar().code)), it) }
    private val nowhere = java.awt.Canvas()

    private fun WindowRig.goes(keys: WindowKeys, p: Press) {
        fun one(e: KeyEvent) { if (!keys.first(e) && !test.scene.sendKeyEvent(e)) keys.then(e) }
        one(KeyEvent(p.key, KeyEventType.KeyDown, isCtrlPressed = p.ctrl, isShiftPressed = p.shift))
        // Backspace is typed, too, as from a real keyboard.
        val typed = p.letter ?: '\b'.takeIf { p.key == Key.Backspace && !p.ctrl }
        if (typed != null) one(KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = typed.code, nativeEvent = AwtKeyEvent(nowhere, AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, typed)))
        one(KeyEvent(p.key, KeyEventType.KeyUp, isCtrlPressed = p.ctrl, isShiftPressed = p.shift))
    }

    /** What [content]'s field, which has the keyboard, holds and where its caret is, after [presses]: with a rest after each, or all in one go. */
    private fun typed(presses: List<Press>, rests: Boolean, clip: String? = "PEAR", content: @Composable (AppStore) -> Unit): String {
        lateinit var keys: WindowKeys; var got = ""
        inWindow(clipboard = SomebodysClipboard(clip), content = { store -> keys = remember { WindowKeys(store, store.scope) { 900f } }; content(store) }) {
            frames(20)
            if (rests) presses.forEach { p -> test.runOnUiThread { goes(keys, p) }; frames(8) } else test.runOnUiThread { presses.forEach { goes(keys, it) } }
            frames(presses.size * 6 + 40)
            val node = test.onAllNodes(isFocused()).fetchSemanticsNodes().last { it.config.getOrNull(SemanticsProperties.EditableText) != null }
            got = "${node.config[SemanticsProperties.EditableText].text} ${node.config.getOrNull(SemanticsProperties.TextSelectionRange)}"
        }
        return got
    }

    @Composable private fun ofText(start: String) {
        var text by remember { mutableStateOf(start) }
        OutlinedTextField(text, { text = it }, Modifier.size(400.dp, 200.dp).takesKeyboard())
    }
    @Composable private fun ofValue(start: String) {
        var value by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
        BasicTextField(value, { value = it }, Modifier.size(400.dp, 200.dp).takesKeyboard())
    }

    private val moves = listOf(
        Press(Key.DirectionLeft), Press(Key.DirectionRight), Press(Key.DirectionUp), Press(Key.DirectionDown), Press(Key.MoveHome), Press(Key.MoveEnd),
        Press(Key.PageUp), Press(Key.PageDown), Press(Key.Backspace), Press(Key.Delete),
        Press(Key.DirectionLeft, ctrl = true), Press(Key.DirectionRight, ctrl = true), Press(Key.MoveHome, ctrl = true), Press(Key.MoveEnd, ctrl = true),
        Press(Key.Backspace, ctrl = true), Press(Key.Delete, ctrl = true), Press(Key.DirectionLeft, shift = true), Press(Key.MoveHome, shift = true),
        Press(Key.V, ctrl = true), Press(Key.A, ctrl = true), Press(Key.X, ctrl = true), Press(Key.Insert, shift = true),
    )

    @Test
    fun `each of these keys straight after a letter, and a letter straight after it, in a field in the window`() {
        val wrong = moves.mapNotNull { m ->
            val keys = words("an") + m + words("oak") + m + words("d")
            val slow = typed(keys, rests = true) { ofValue("pears and\nplums ") }; val fast = typed(keys, rests = false) { ofValue("pears and\nplums ") }
            "$m: [$slow] became [$fast]".takeIf { slow != fast }
        }
        assertEquals(emptyList(), wrong)
    }

    /** Where nothing waited, that was because nobody was seen to type: this is what says so should a later Compose keep it elsewhere. */
    @Test
    fun `the window knows whether a text field has the keyboard, and what is no text field has no key wait`() {
        lateinit var keys: WindowKeys; val there = FocusRequester()
        inWindow(content = { store -> keys = remember { WindowKeys(store, store.scope) { 900f } }; Column { ofText(""); Box(Modifier.size(20.dp).focusRequester(there).focusable()) } }) {
            frames(20); assertTrue(store.open.field() != null)
            test.runOnUiThread { goes(keys, words("a")[0]); assertTrue(keys.first(KeyEvent(Key.MoveHome, KeyEventType.KeyDown)), "it waits for the letter") }
            frames(20); test.runOnUiThread { there.requestFocus() }; frames(20)
            assertEquals(null, store.open.field())
            test.runOnUiThread { for (p in words("ab") + moves) { goes(keys, p); assertFalse(keys.first(KeyEvent(Key.MoveHome, KeyEventType.KeyDown)), "$p") } }
        }
    }

    @Test
    fun `and in a dialog, whose field knows its text only`() {
        @Composable fun ask() = AlertDialog(onDismissRequest = {}, confirmButton = {}, text = { ofText("pears and\nplums ") })
        val keys = words("ab") + Press(Key.DirectionLeft) + words("cd") + Press(Key.MoveHome) + words("ef") + Press(Key.Backspace) + words("gh") + Press(Key.MoveEnd) + words("i")
        val slow = typed(keys, rests = true) { ask() }
        assertEquals("eghacdbpears andi\nplums", slow.substringBefore("  "), "typed slowly")
        assertEquals(slow, typed(keys, rests = false) { ask() })
    }

    /** Whatever comes together, as it comes: the slow one says what is right. */
    @Test
    fun `any of them in any order`() {
        for (seed in 1..8) {
            val dice = Random(seed)
            val keys = List(30) { if (dice.nextInt(3) > 0) words(('a'..'z').random(dice).toString()) else listOf(moves.random(dice)) }.flatten()
            val slow = typed(keys, rests = true) { ofText("pears and\nplums and more\nof them ") }
            assertEquals(slow, typed(keys, rests = false) { ofText("pears and\nplums and more\nof them ") }, "$seed: $keys")
        }
    }

    /** Enter is Yes and Send: it does that where it was pressed, or not at all. */
    @Test
    fun `what waits is not for the field that somebody has clicked meanwhile`() {
        val entered = mutableListOf<String>(); lateinit var keys: WindowKeys
        @Composable fun field(of: String, first: Boolean) {
            var text by remember { mutableStateOf("") }
            BasicTextField(text, { text = it }, Modifier.size(300.dp, 40.dp).testTag(of).then(if (first) Modifier.takesKeyboard() else Modifier).onPreviewKeyEvent { e ->
                if (e.key == Key.Enter && e.type == KeyEventType.KeyDown) entered += "$of: $text"
                e.key == Key.Enter
            })
        }
        inWindow(content = { store -> keys = remember { WindowKeys(store, store.scope) { 900f } }; Column { field("here", true); field("there", false) } }) {
            frames(20)
            test.runOnUiThread { (words("ab") + Press(Key.MoveHome) + words("x") + Press(Key.Enter)).forEach { goes(keys, it) } }
            assertEquals(emptyList(), entered, "it waits for the letters")
            test.onNode(hasTestTag("there")).performMouseInput { click() }; frames(20)
            assertTrue(entered.none { it.startsWith("there") }, "$entered")
            test.onNode(hasTestTag("here")).performMouseInput { click() }; frames(20)
            test.runOnUiThread { (Press(Key.MoveEnd).let(::listOf) + words("c") + Press(Key.MoveHome) + words("y") + Press(Key.Enter)).forEach { goes(keys, it) } }; frames(20)
            assertEquals(1, entered.count { it.startsWith("here: y") && it.endsWith("c") }, "$entered")
        }
    }

    // ------------------------------------------------------------ the app's own boxes

    private val at = ServedWindow()
    private fun WindowRig.fast(ps: List<Press>) = test.runOnUiThread { ps.forEach { goes(at.keys, it) } }
    private fun WindowRig.box() = test.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }.lastOrNull()

    @Test
    fun `in the session's message box, and what Enter sends is all of it, once`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7))
        open {
            test.runOnUiThread { store.openSession("orchard") }; frames(30)
            fast(words("ears an") + Press(Key.MoveHome) + words("p") + Press(Key.MoveEnd) + words("d plumz") + Press(Key.Backspace) + words("s")); frames(60)
            assertEquals("pears and plums", box())
            fast(words(" too") + Press(Key.DirectionLeft, ctrl = true) + words("me ") + Press(Key.Enter) + words("next")); frames(60)
            val sent = did(this).filter { "/keys" in it }
            assertEquals(1, sent.size, "$sent"); assertTrue("pears and plums me too" in sent[0], "$sent")
            assertEquals("next", box())
        }
    }

    @Test
    fun `a line broken and then an arrow, and what was sent before by the arrow up`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7))
        open {
            test.runOnUiThread { store.openSession("orchard") }; frames(30)
            fast(words("one") + Press(Key.Enter, shift = true) + words("two") + Press(Key.MoveHome) + words("x") + Press(Key.DirectionUp) + words("y")); frames(60)
            assertEquals("oyne\nxtwo", box())
            fast(listOf(Press(Key.A, ctrl = true), Press(Key.Backspace)) + words("first") + Press(Key.Enter)); frames(60); did(this)
            fast(words("a") + Press(Key.Backspace) + Press(Key.DirectionUp) + words("!")); frames(60)
            assertEquals("first!", box())
        }
    }

    /** The app's own keys come after what was typed before them, and are not lost by waiting. */
    @Test
    fun `Ctrl N and Ctrl K straight after a letter do what they do, once, and what follows is for that`() = with(at) {
        open(View.SESSIONS) {
            test.runOnUiThread { store.openSession("orchard") }; frames(30)
            fast(words("half") + Press(Key.K, ctrl = true) + words("meadow") + Press(Key.Enter)); frames(60)
            assertEquals("meadow", store.sessionName.value); assertEquals("half", store.drafts["sess:orchard"])
            fast(words("ab") + Press(Key.N, ctrl = true) + words("cd")); frames(30); did(this)
            assertEquals(1, asked.count { it.startsWith("POST /v1/chats") }, "$asked")
            assertEquals("ab", store.drafts["sess:meadow"])
        }
    }

    @Test
    fun `in the field of Rename`() = with(at) {
        open {
            menuOf(this, "orchard"); inMenu(this, "Rename…"); frames(20)
            fast(listOf(Press(Key.A, ctrl = true)) + words("ears") + Press(Key.MoveHome) + words("p") + Press(Key.Enter)); frames(40)
            assertTrue(did(this).any { "/rename" in it && "\"pears\"" in it }, "$asked")
        }
    }
}
