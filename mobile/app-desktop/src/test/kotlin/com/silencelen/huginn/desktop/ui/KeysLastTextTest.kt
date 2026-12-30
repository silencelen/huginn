package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.silencelen.huginn.ui.BoxText
import com.silencelen.huginn.ui.system.Composer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What comes into a box by something else than typing: nothing typed is lost by it, and the next letter goes on where one was. */
@OptIn(ExperimentalTestApi::class)
class KeysLastTextTest {
    /** The phone's message box, with its text from outside. */
    private fun inBox(text: String, does: ComposeUiTest.(set: (String) -> Unit) -> Unit): String {
        var draft by mutableStateOf(text)
        runComposeUiTest {
            setContent { Composer(value = draft, onValueChange = { draft = it }, onSend = {}) }
            does { draft = it; waitForIdle() }
            waitForIdle()
            assertEquals(draft, onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        }
        return draft
    }

    /** The phone puts it on the line after what has been typed since (`foldBack`). */
    @Test
    fun `one letter typed and the message comes back that ends with that letter`() = assertEquals("even\nwater the pears, please", inBox("") { set ->
        onNode(hasSetTextAction()).performTextInput("e"); waitForIdle(); set("e\nwater the pears, please"); onNode(hasSetTextAction()).performTextInput("ven")
    })

    @Test
    fun `a message of nothing but a picture comes back to what has been typed since`() = assertEquals("and when", BoxText.cameBack("", "and when"))

    @Test
    fun `whatever is in it, nothing typed is lost and no sign is cut in half`() {
        val bits = listOf("a", "b", " ", "\n", "\uD83C\uDF50", "\uD83C\uDF51", "\uD83D\uDC68\u200D\uD83C\uDF3E", "e\u0301", "ab", "aab")
        val dice = kotlin.random.Random(7)
        fun some() = List(dice.nextInt(7)) { bits.random(dice) }.joinToString("")
        fun broken(t: String, at: Int) = at in 1 until t.length && t[at - 1].isHighSurrogate() && t[at].isLowSurrogate()
        repeat(200_000) {
            val old = some(); val a = dice.nextInt(old.length + 1); val b = if (dice.nextInt(3) == 0) dice.nextInt(old.length + 1) else a
            if (broken(old, a) || broken(old, b)) return@repeat
            val now = when (dice.nextInt(5)) { 0 -> BoxText.cameBack(some(), old); 1 -> com.silencelen.huginn.desktop.attach.appendDropped(old, some()); 2 -> old + "\n" + some(); 3 -> some(); else -> old.take(a) + some() + old.drop(b.coerceAtLeast(a)) }
            val got = BoxText.follows(TextFieldValue(old, TextRange(a, b)), now)
            assertEquals(now, got.text)
            assertTrue(got.selection.min >= 0 && got.selection.max <= now.length, "[$old] $a $b [$now] ${got.selection}")
            assertTrue(!broken(now, got.selection.start) && !broken(now, got.selection.end), "[$old] $a $b [$now] ${got.selection}")
        }
    }

    @Test
    fun `selected backwards it stays selected backwards, and the same words are`() {
        val got = BoxText.follows(TextFieldValue("pears and plums", TextRange(9, 6)), "the message\n\npears and plums")
        assertEquals("and", got.text.substring(got.selection.min, got.selection.max)); assertTrue(got.selection.reversed)
    }

    /** Ctrl A, and then words are dragged in from another window: the next letter goes on after them. */
    @Test
    fun `what is dropped on a box whose words are selected is not selected with them`() {
        val now = com.silencelen.huginn.desktop.attach.appendDropped("pears and plums", "a quote")
        val got = BoxText.follows(TextFieldValue("pears and plums", TextRange(0, 15)), now)
        assertTrue(got.selection.collapsed, "${got.selection} of ${now.length}: the next letter takes the place of all that")
    }

    /** All of it selected, the microphone, and a letter by hand. */
    @Test
    fun `dictated words are not selected with what was selected before`() = assertEquals("pears and plums are ripe!", inBox("pears and plums") { set ->
        onNode(hasSetTextAction()).performTextInputSelection(TextRange(0, 15)); waitForIdle(); set("pears and plums are ripe"); onNode(hasSetTextAction()).performTextInput("!")
    })

    @Test
    fun `a hundred thousand letters`() {
        val long = "pears and plums. ".repeat(6000); val was = TextFieldValue(long, TextRange(50_000))
        // What it takes of the processor, and the best of ten rounds: by the clock it was 11 ms on a machine that was building something else beside it.
        val used = java.lang.management.ManagementFactory.getThreadMXBean()
        val each = (1..10).minOf { val at = used.currentThreadCpuTime; repeat(10) { BoxText.follows(was, long.take(50_000) + "x" + long.drop(50_000)) }; used.currentThreadCpuTime - at } / 10 / 1_000_000
        assertTrue(each < 8, "$each ms each time")
    }
}
