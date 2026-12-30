package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import kotlin.test.Test
import kotlin.test.assertEquals

/** The mouse is faster than keys that wait to be drawn: what was typed before a click is still for what stood there before it. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeysLastClicksTest {
    private val at = ServedWindow()
    private fun WindowRig.fast(ps: List<LastPress>) = test.runOnUiThread { ps.forEach { p -> eventsOf(p).forEach { at.goes(this, it) } } }
    private fun WindowRig.clicks(what: SemanticsMatcher) = test.onAllNodes(what).onFirst().performMouseInput { click() }
    private fun WindowRig.box() = test.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull { it.config.getOrNull(SemanticsProperties.EditableText) != null }?.config?.get(SemanticsProperties.EditableText)?.text
    private val home = LastPress(Key.MoveHome); private val enter = LastPress(Key.Enter)
    private val row = { name: String -> hasText(name) and hasClickAction() }

    /**
     * [first] in orchard's box, drawn, then [keys] at once, [drawn] drawings, and a click on meadow. What the server was told and what both
     * drafts are. With [later] what is asked for a turn of its own gets that after the next drawing, as it may be in the app.
     */
    private fun goes(first: String, keys: List<LastPress>, drawn: Int, later: Boolean = false, onto: SemanticsMatcher = row("meadow"), half: String = ""): String {
        var got = ""
        at.sessions = listOf(ServedWindow.Row("orchard", 7), ServedWindow.Row("meadow", 8))
        at.open {
            val turns = ArrayDeque<() -> Unit>()
            fun draws(n: Int) = repeat(n) { frames(1); test.runOnUiThread { while (turns.isNotEmpty()) turns.removeFirst()() } }
            if (half.isNotEmpty()) store.drafts.set("sess:meadow", half)
            test.runOnUiThread { store.openSession("orchard") }; frames(40)
            fast(lastWords(first)); frames(20)
            if (later) store.keyboard.ahead.turn = { turns += it }
            fast(keys); draws(drawn)
            clicks(onto); draws(80)
            val sent = at.did(this).filter { "/keys" in it }.map { it.substringAfter("sessions/").substringBefore("/") + ":" + it.substringAfter("\"text\":").substringBefore(",\"keys") }
            got = "sent $sent orchard [${store.drafts["sess:orchard"]}] meadow [${store.drafts["sess:meadow"]}]"
        }
        return got
    }

    @Test
    fun `a letter after Home and then a click on another session`() {
        val wrong = (0..3).flatMap { n -> listOf(false, true).mapNotNull { l -> goes("ears", home.let(::listOf) + lastWords("p"), n, l).takeIf { it != "sent [] orchard [pears] meadow []" }?.let { "$n $l: $it" } } }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `Enter after Home and a letter, and then a click on another session`() {
        val wrong = (0..3).flatMap { n -> listOf(false, true).mapNotNull { l -> goes("ears", home.let(::listOf) + lastWords("p") + enter, n, l).takeIf { it != "sent [orchard:\"pears\"] orchard [] meadow []" }?.let { "$n $l: $it" } } }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `Enter after an arrow, and then a click on another session`() {
        val wrong = (0..3).flatMap { n -> listOf(false, true).mapNotNull { l -> goes("pears", listOf(LastPress(Key.DirectionLeft), enter), n, l).takeIf { it != "sent [orchard:\"pears\"] orchard [] meadow []" }?.let { "$n $l: $it" } } }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** Nobody has pressed Enter in meadow. */
    @Test
    fun `Enter after letters, and then a click on another session where a message is half written`() {
        val wrong = (0..3).flatMap { n -> listOf(false, true).mapNotNull { l -> goes("", lastWords("yes") + enter, n, l, half = "please do not").takeIf { it != "sent [orchard:\"yes\"] orchard [] meadow [please do not]" }?.let { "$n $l: $it" } } }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `a letter after Home and then a click on Send`() {
        val got = goes("ears", home.let(::listOf) + lastWords("p"), 0, onto = (hasContentDescription("Send") or hasText("Send")) and hasClickAction())
        assertEquals("sent [orchard:\"pears\"] orchard [] meadow []", got)
    }

    /** As with Ctrl V, Enter, and on to the next one. Nobody has pressed Enter there, and what is half written there is sent to nobody. */
    @Test
    fun `an arrow, Enter, and a click on another session where a message is half written`() {
        val wrong = (0..3).flatMap { n -> listOf(false, true).mapNotNull { l -> goes("pears", listOf(LastPress(Key.DirectionLeft), enter), n, l, half = "please do not").takeIf { it != "sent [orchard:\"pears\"] orchard [] meadow [please do not]" }?.let { "$n $l: $it" } } }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** Sent before is recalled in one box: Escape and the arrow down there bring back that box's words, and nothing in another. */
    @Test
    fun `Escape in another session while a message sent before is recalled in this one`() {
        var got = ""
        at.sessions = listOf(ServedWindow.Row("orchard", 7), ServedWindow.Row("meadow", 8))
        at.open {
            store.drafts.set("sess:meadow", "water the plums")
            test.runOnUiThread { store.openSession("orchard") }; frames(40)
            fast(lastWords("first") + enter); frames(30); fast(lastWords("half")); frames(10); fast(listOf(home, LastPress(Key.DirectionUp))); frames(20)
            val recalled = box(); clicks(row("meadow")); frames(60)
            fast(listOf(LastPress(Key.Escape))); frames(20)
            got = "recalled [$recalled] meadow [${store.drafts["sess:meadow"]}]"
        }
        assertEquals("recalled [first] meadow [water the plums]", got)
    }
}
