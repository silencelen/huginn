package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.ui.system.takesKeyboard
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** A key that is pressed, for the tests of this review. */
internal class LastPress(val key: Key, val letter: Char? = null, val ctrl: Boolean = false, val shift: Boolean = false) {
    override fun toString() = letter?.toString() ?: "<${if (ctrl) "Ctrl " else ""}${if (shift) "Shift " else ""}${key.toString().removePrefix("Key: ")}>"
}
internal fun lastWords(w: String) = w.map { LastPress(Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.lowercaseChar().code)), it) }
private val nowhere = java.awt.Canvas()

/** What a real keyboard says for [p]: down, what it types, and up. */
@OptIn(InternalComposeUiApi::class)
internal fun eventsOf(p: LastPress): List<KeyEvent> = listOfNotNull(
    KeyEvent(p.key, KeyEventType.KeyDown, isCtrlPressed = p.ctrl, isShiftPressed = p.shift),
    (p.letter ?: '\b'.takeIf { p.key == Key.Backspace && !p.ctrl } ?: '\n'.takeIf { p.key == Key.Enter })?.let { KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = it.code, isShiftPressed = p.shift, nativeEvent = AwtKeyEvent(nowhere, AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, it)) },
    KeyEvent(p.key, KeyEventType.KeyUp, isCtrlPressed = p.ctrl, isShiftPressed = p.shift),
)

/** The same keys say the same, whether a computer is fast or slow. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeysLastFieldsTest {
    private fun WindowRig.one(keys: WindowKeys, e: KeyEvent) { if (!keys.first(e) && !test.scene.sendKeyEvent(e)) keys.then(e) }

    /** What the field holds after [presses], with so many drawings after each event as [gap] says. */
    private fun typed(presses: List<LastPress>, gap: () -> Int, content: @Composable (AppStore) -> Unit): String {
        lateinit var keys: WindowKeys; var got = ""
        inWindow(clipboard = SomebodysClipboard("PEAR"), content = { store -> keys = remember { WindowKeys(store, store.scope) { 900f } }; content(store) }) {
            frames(20)
            for (p in presses) for (e in eventsOf(p)) { test.runOnUiThread { one(keys, e) }; val n = gap(); if (n > 0) frames(n) }
            frames(presses.size * 6 + 40)
            val node = test.onAllNodes(isFocused()).fetchSemanticsNodes().last { it.config.getOrNull(SemanticsProperties.EditableText) != null }
            got = "${node.config[SemanticsProperties.EditableText].text} ${node.config.getOrNull(SemanticsProperties.TextSelectionRange)}"
        }
        return got
    }
    private val slowly = { 6 }
    private val atOnce = { 0 }

    @Composable private fun ofText(start: String) {
        var text by remember { mutableStateOf(start) }
        OutlinedTextField(text, { text = it }, Modifier.size(400.dp, 200.dp).takesKeyboard())
    }
    @Composable private fun ofValue(start: String) {
        var value by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
        BasicTextField(value, { value = it }, Modifier.size(400.dp, 200.dp).takesKeyboard())
    }
    private fun same(start: String, vararg keys: LastPress) {
        val all = keys.toList()
        val right = typed(all, slowly) { ofValue(start) }
        assertEquals(right, typed(all, atOnce) { ofValue(start) }, "$all in [$start]")
    }
    private val back = LastPress(Key.Backspace); private val delete = LastPress(Key.Delete)

    @Test fun `Backspace twice after words were selected`() = same("pears and plums", LastPress(Key.DirectionLeft, ctrl = true, shift = true), back, back)
    @Test fun `Delete twice after words were selected`() = same("pears and plums", LastPress(Key.MoveHome), LastPress(Key.DirectionRight, ctrl = true, shift = true), delete, delete)
    @Test fun `Backspace twice behind an emoji`() = same("pears\uD83C\uDF50", back, back)
    @Test fun `Backspace twice, the second one behind an emoji`() = same("pears\uD83C\uDF50s", back, back)
    @Test fun `Backspace twice at the front of a line`() = same("pears\n\nplums", LastPress(Key.MoveHome), back, back, back)
    @Test fun `Shift Enter, Backspace, letters`() = same("pears", LastPress(Key.Enter), back, *lastWords("ab").toTypedArray(), back, LastPress(Key.Enter), *lastWords("c").toTypedArray())

    private val some = listOf(
        LastPress(Key.DirectionLeft), LastPress(Key.DirectionRight), LastPress(Key.DirectionUp), LastPress(Key.DirectionDown), LastPress(Key.MoveHome), LastPress(Key.MoveEnd),
        back, back, back, delete, delete, LastPress(Key.Enter), LastPress(Key.Enter),
        LastPress(Key.DirectionLeft, ctrl = true), LastPress(Key.DirectionRight, ctrl = true), LastPress(Key.Backspace, ctrl = true), LastPress(Key.Delete, ctrl = true),
        LastPress(Key.DirectionLeft, shift = true), LastPress(Key.MoveHome, shift = true), LastPress(Key.DirectionLeft, ctrl = true, shift = true),
        LastPress(Key.V, ctrl = true), LastPress(Key.A, ctrl = true), LastPress(Key.X, ctrl = true), LastPress(Key.Z, ctrl = true), LastPress(Key.Y, ctrl = true),
    )

    /** Of a computer that is a little slow: none, one or two drawings between two events. What goes wrong is told in one list. */
    private fun dice(seeds: IntRange, of: List<LastPress>, gaps: (Random) -> () -> Int, content: @Composable (AppStore) -> Unit) {
        val wrong = seeds.mapNotNull { seed ->
            val dice = Random(seed)
            val keys = List(24) { if (dice.nextInt(2) > 0) lastWords(('a'..'z').random(dice).toString()) else listOf(of.random(dice)) }.flatten()
            val right = typed(keys, slowly, content); val got = typed(keys, gaps(Random(seed)), content)
            "$seed: $keys\n   slowly [$right]\n   got    [$got]".takeIf { right != got }
        }
        assertEquals("", wrong.joinToString("\n"), "${wrong.size} of ${seeds.count()}")
    }

    @Test fun `any keys at once`() = dice(100..130, some.filter { it.key != Key.Z && it.key != Key.Y }, { { 0 } }) { ofValue("pears and\nplums and more\nof them ") }
    @Test fun `any keys with none, one or two drawings between them`() = dice(200..230, some.filter { it.key != Key.Z && it.key != Key.Y }, { r -> { r.nextInt(3) } }) { ofValue("pears and\nplums and more\nof them ") }
    @Test fun `any keys with one drawing between them, in a field that knows its text only`() = dice(300..320, some.filter { it.key != Key.Z && it.key != Key.Y }, { { 1 } }) { ofText("pears and\nplums and more\nof them ") }
    /** Undo takes back in steps that go by the clock, so letters are what is compared here, and nothing may be lost for good. */
    @Test fun `with undo and redo`() = dice(400..415, listOf(LastPress(Key.Z, ctrl = true), LastPress(Key.Y, ctrl = true), LastPress(Key.MoveHome), back, LastPress(Key.V, ctrl = true)), { r -> { r.nextInt(3) } }) { ofValue("pears ") }
}
