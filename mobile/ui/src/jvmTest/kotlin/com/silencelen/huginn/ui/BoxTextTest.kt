package com.silencelen.huginn.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.silencelen.huginn.ui.system.Composer
import kotlin.test.Test
import kotlin.test.assertEquals

/** What somebody has typed stays theirs, and the caret where they write, whatever is put beside it. */
@OptIn(ExperimentalTestApi::class)
class BoxTextTest {
    private fun box(text: String) = text.indexOf('|').let { TextFieldValue(text.replace("|", ""), TextRange(it)) }
    private fun said(v: TextFieldValue) = v.text.replaceRange(v.selection.end, v.selection.end, "|")
    private fun follows(was: String, now: String) = said(BoxText.follows(box(was), now))

    @Test
    fun `not a space and not a line of what was typed is lost beside a message that comes back`() {
        for (typed in listOf("and ", "and\n", " and", "\nand", " ", "\n", "and", "", " a \n b \n\n")) {
            val now = BoxText.cameBack("the message", typed)
            assertEquals(true, now.startsWith("the message") && now.endsWith(typed), "[$typed] became [$now]")
        }
        assertEquals("the message", BoxText.cameBack("the message", ""))
        assertEquals("the message\n\nand", BoxText.cameBack("the message", "and"))
        assertEquals("the message\nand", BoxText.cameBack("the message\n", "and"))
        assertEquals("", BoxText.cameBack("", ""))
    }

    @Test
    fun `the caret goes with what is put before it and stays before what is put behind it`() {
        assertEquals("the message\n\nand |when", follows("and |when", "the message\n\nand when"))
        assertEquals("the message\n\nand wh|", follows("and wh|", "the message\n\nand wh"))
        assertEquals("p|ears\n\n> quoted", follows("p|ears", "pears\n\n> quoted"))
        // A quote and dictated words are put where one writes, and one goes on after them.
        assertEquals("pears\n\n> quoted|", follows("pears|", "pears\n\n> quoted"))
        assertEquals("pears and apples|", follows("pears|", "pears and apples"))
        // One that came back by itself, as the phone puts it: whoever is in the middle of a word goes on with it.
        assertEquals("and wh|\nthe message", follows("and wh|", "and wh\nthe message"))
        assertEquals("a chip|", follows("|", "a chip"))
        assertEquals("ab|", follows("aXb|", "ab"))
        assertEquals("a|b", follows("aX|b", "ab"))
        assertEquals("|", follows("gone|", ""))
        assertEquals("another|", follows("on|e", "another"))
    }

    @Test
    fun `the same message twice, and one that begins like what was typed`() {
        assertEquals("pears\n\npears|", follows("pears|", "pears\n\npears"))
        assertEquals("and then\n\nand |", follows("and |", "and then\n\nand "))
    }

    /** [ and ] stand round what is selected. */
    private fun marked(text: String) = TextFieldValue(text.replace("[", "").replace("]", ""), TextRange(text.indexOf('['), text.indexOf(']') - 1))
    private fun shown(v: TextFieldValue) = if (v.selection.collapsed) said(v) else v.text.replaceRange(v.selection.max, v.selection.max, "]").replaceRange(v.selection.min, v.selection.min, "[")

    /** What is selected is what somebody has selected, or the next letter would take the place of the new words, too. */
    @Test
    fun `new words are never selected along with what was`() {
        for ((was, now, wants) in listOf(
            Triple("[pears]", "pears and apples", "pears and apples|"),
            Triple("[pears]", "pears\n\n> quoted", "pears\n\n> quoted|"),
            Triple("ripe [pears]", "ripe pears and apples", "ripe pears and apples|"),
            Triple("ripe [pears] today", "ripe plums today", "ripe plums| today"),
            Triple("ripe [pears] today", "ripe  today", "ripe | today"),
            Triple("[pears]", "", "|"),
            Triple("[pears]", "plums", "plums|"),
            // Beside it, and what is selected stays so.
            Triple("[ripe] pears", "ripe pears and apples", "[ripe] pears and apples"),
            Triple("[pears]", "the message\n\npears", "the message\n\n[pears]"),
            // As the phone puts back what could not be sent.
            Triple("[pears]", "pears\nthe message", "[pears]\nthe message"),
        )) assertEquals(wants, shown(BoxText.follows(marked(was), now)), "$was, then $now")
    }

    @Test
    fun `selected from its end to its front it stays so, and nothing falls outside the text`() {
        val back = TextFieldValue("pears", TextRange(5, 0))
        assertEquals(TextRange(18, 13), BoxText.follows(back, "the message\n\npears").selection)
        assertEquals(TextRange(16), BoxText.follows(back, "pears and apples").selection)
        val texts = listOf("", "a", "aa", "aba", "\n", "a\n", "a\na", "a\n\na", "ab ab", "\uD83C\uDF50a")
        for (was in texts) for (now in texts) for (from in 0..was.length) for (to in 0..was.length) {
            val got = BoxText.follows(TextFieldValue(was, TextRange(from, to)), now)
            assertEquals(now, got.text); assertEquals(true, got.selection.max <= now.length, "[$was] $from $to became [$now] ${got.selection}")
        }
    }

    @Test
    fun `a picture that could not be sent adds no empty lines to what was typed`() = assertEquals("and when", BoxText.cameBack("", "and when"))

    /** The message box of the phone, with its text from outside. */
    private fun inBox(text: String, does: androidx.compose.ui.test.ComposeUiTest.(set: (String) -> Unit) -> Unit): String {
        var draft by mutableStateOf(text)
        runComposeUiTest {
            setContent { Composer(value = draft, onValueChange = { draft = it }, onSend = {}) }
            does { draft = it; waitForIdle() }
            waitForIdle()
            assertEquals(draft, onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        }
        return draft
    }

    @Test
    fun `in the phone's box one goes on where one was, whatever has come into it`() {
        assertEquals("and when\nthe message", inBox("") { set ->
            onNode(hasSetTextAction()).performTextInput("and wh"); waitForIdle(); set("and wh\nthe message"); onNode(hasSetTextAction()).performTextInput("en")
        })
        assertEquals("the message\n\nand when", inBox("") { set ->
            onNode(hasSetTextAction()).performTextInput("and "); waitForIdle(); set("the message\n\nand "); onNode(hasSetTextAction()).performTextInput("when")
        })
        assertEquals("pears and apples!", inBox("") { set ->
            onNode(hasSetTextAction()).performTextInput("pears"); waitForIdle(); set("pears and apples"); onNode(hasSetTextAction()).performTextInput("!")
        })
    }

    @Test
    fun `a draft that was there goes on at its end, and one that is emptied begins anew`() {
        assertEquals("half a word", inBox("half a w") { onNode(hasSetTextAction()).performTextInput("ord") })
        assertEquals("next", inBox("the first") { set -> set(""); onNode(hasSetTextAction()).performTextInput("next") })
    }
}
