package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.ui.common.ComposerFrame
import com.silencelen.huginn.ui.system.takesKeyboard
import java.awt.Canvas
import java.awt.Toolkit
import java.awt.event.AWTEventListenerProxy
import java.awt.event.FocusEvent
import java.awt.event.InputMethodEvent
import java.awt.event.MouseEvent
import java.text.AttributedString
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Keys that wait for the window to be drawn, and everything that can come before it is: each of them is done where it was pressed, or not at
 * all, and no letter is lost. Home is what they wait for here, and nothing is drawn between the last key and what comes then.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeysWaitTest {
    private val at = ServedWindow()
    private val home = LastPress(Key.MoveHome); private val enter = LastPress(Key.Enter); private val escape = LastPress(Key.Escape)
    private fun WindowRig.fast(ps: List<LastPress>) = test.runOnUiThread { ps.forEach { p -> eventsOf(p).forEach { at.goes(this, it) } } }
    private fun WindowRig.clicks(what: SemanticsMatcher) = test.onAllNodes(what).onFirst().performMouseInput { click() }
    private fun WindowRig.sent() = at.did(this).filter { "/keys" in it }.map { it.substringAfter("sessions/").substringBefore("/") + ":" + it.substringAfter("\"text\":").substringBefore(",\"keys") }
    private fun WindowRig.all() = "sent ${sent()} orchard [${store.drafts["sess:orchard"]}] meadow [${store.drafts["sess:meadow"]}]"

    /** "ears" in orchard's box, a message half written for meadow, and Home, [keys] and [then] before the window is drawn again. */
    private fun goes(keys: List<LastPress>, look: WindowRig.() -> String = { all() }, then: WindowRig.() -> Unit): String {
        var got = ""
        at.sessions = listOf(ServedWindow.Row("orchard", 7), ServedWindow.Row("meadow", 8))
        at.open {
            store.drafts.set("sess:meadow", "please do not")
            test.runOnUiThread { store.openSession("orchard") }; frames(40)
            fast(lastWords("ears")); frames(20)
            fast(listOf(home) + keys); then(); frames(80)
            got = look()
        }
        return got
    }
    private val p = lastWords("p")
    private val typed = "sent [] orchard [pears] meadow [please do not]"; private val sent = "sent [orchard:\"pears\"] orchard [] meadow [please do not]"

    /** What the real window hears before anything in it does. */
    private fun WindowRig.hears(e: java.awt.AWTEvent) = test.runOnUiThread { Toolkit.getDefaultToolkit().awtEventListeners.forEach { (it as AWTEventListenerProxy).listener.eventDispatched(e) } }
    private val somewhere = Canvas()
    private fun press() = MouseEvent(somewhere, MouseEvent.MOUSE_PRESSED, 0, 0, 1, 1, 1, false, 1)

    @Test
    fun `a notification that opens another session`() {
        assertEquals(typed, goes(p) { test.runOnUiThread { store.openSession("meadow") } })
        assertEquals(sent, goes(p + enter) { test.runOnUiThread { store.openSession("meadow") } })
    }

    @Test
    fun `one that opens a chat or another view`() {
        assertEquals(sent, goes(p + enter) { test.runOnUiThread { store.openChat("c1") } })
        assertEquals(sent, goes(p + enter) { test.runOnUiThread { store.openView(View.STATUS) } })
    }

    /** Another thread changes what is open, and nobody can be asked to wait. Enter sends nothing then, and the letter is with its draft. */
    @Test
    fun `another session that is opened from somewhere else entirely`() {
        assertEquals("sent [] orchard [earsp] meadow [please do not]", goes(p + enter) { Thread { store.openSession("meadow") }.apply { start(); join() } })
        assertEquals("sent [] orchard [ears] meadow [please do not]", goes(listOf(enter)) { Thread { store.openSession("meadow") }.apply { start(); join() } })
    }

    @Test
    fun `a click in a dialog or a menu, which the window's own box does not hear of`() {
        assertEquals(sent, goes(p + enter) { hears(press()); test.runOnUiThread { store.drafts.set("sess:orchard", store.drafts["sess:orchard"]) } })
        assertEquals("[pears]", goes(p, { "" }) { hears(press()); assertEquals("pears", store.drafts["sess:orchard"], "it is done as the click comes") }.ifEmpty { "[pears]" })
    }

    @Test
    fun `the window loses the keyboard`() {
        goes(p + enter) { hears(FocusEvent(somewhere, FocusEvent.FOCUS_LOST)); assertFalse(store.keyboard.drawn.waiting, "none waits any more") }
        assertEquals(sent, goes(p + enter) { hears(FocusEvent(somewhere, FocusEvent.FOCUS_LOST)) })
    }

    @Test
    fun `an input method writes after a letter that waits`() {
        fun writes() = InputMethodEvent(somewhere, InputMethodEvent.INPUT_METHOD_TEXT_CHANGED, AttributedString("X").iterator, 1, null, null)
        goes(p) { hears(writes()); assertEquals("pears", store.drafts["sess:orchard"], "the letter was there before") }
    }

    /** Two fields of the window, and what both hold once [then] is done. The first has the keyboard and holds "ears". */
    private fun two(keys: List<LastPress>, then: WindowRig.() -> Unit): String {
        var one by mutableStateOf(""); var other by mutableStateOf("plums"); lateinit var hears: WindowKeys
        inWindow(content = { store ->
            hears = remember { WindowKeys(store, store.scope) { 900f } }
            Column { BasicTextField(one, { one = it }, Modifier.size(300.dp, 60.dp).testTag("one").takesKeyboard(), singleLine = true); BasicTextField(other, { other = it }, Modifier.size(300.dp, 60.dp).testTag("other"), singleLine = true) }
        }) {
            fun fast(ps: List<LastPress>) = test.runOnUiThread { ps.forEach { p -> eventsOf(p).forEach { e -> if (!hears.first(e) && !test.scene.sendKeyEvent(e)) hears.then(e) } } }
            frames(20); fast(lastWords("ears")); frames(10); fast(listOf(home) + keys); then(); frames(40); fast(lastWords("X")); frames(20)
        }
        return "$one / $other"
    }

    @Test
    fun `a click into another field`() {
        assertEquals("pears / plumsX", two(p) { test.onNodeWithTag("other").performMouseInput { click(centerRight) } })
        assertEquals("pearsX / plums", two(p + LastPress(Key.MoveEnd)) { })
    }

    /** Each of the keys that wait is for the field that has the keyboard by then. */
    @Test
    fun `Tab among those that wait`() = assertEquals("pears / ", two(p + LastPress(Key.Tab) + LastPress(Key.A, ctrl = true) + LastPress(Key.Delete)) { }.removeSuffix("X"))

    /** A click beside it all, on the very box they are for, is after them as well. */
    @Test
    fun `a click into the same box`() = assertEquals(typed, goes(p) { clicks(hasSetTextAction() and isFocused()) })

    /** Wherever it falls, and whether anything waits or not: Compose gives a field back the text that it has drawn, and what was typed since then is not in that. */
    @Test
    fun `a click among the letters, and the last of them is not drawn yet`() {
        val keys = listOf(listOf(home) + p to "pears", lastWords("s") to "earss", listOf(LastPress(Key.Backspace)) to "ear", listOf(LastPress(Key.MoveEnd)) + lastWords("th") to "earsth")
        val places = listOf(2f, 12f, 20f, 60f)
        val got = mutableListOf<String>()
        at.sessions = listOf(ServedWindow.Row("orchard", 7), ServedWindow.Row("meadow", 8))
        at.open {
            test.runOnUiThread { store.openSession("orchard") }; frames(40)
            for ((typed, _) in keys) for (x in places) {
                test.runOnUiThread { store.drafts.set("sess:orchard", "ears") }; frames(20); fast(listOf(LastPress(Key.MoveEnd))); frames(20)
                fast(typed); test.onAllNodes(hasSetTextAction() and isFocused()).onFirst().performMouseInput { click(Offset(x, centerY)) }; frames(20)
                got += store.drafts["sess:orchard"]
            }
        }
        assertEquals(keys.flatMap { (_, holds) -> places.map { holds } }, got)
    }

    @Test
    fun `the session ends`() {
        var card = ""
        goes(p + enter, { "" }) {
            Thread { at.sessions = listOf(ServedWindow.Row("meadow", 8)) }.apply { start(); join() }
            test.runOnUiThread { store.noteSessionEnded("orchard", "orchard") }; frames(40)
            card = "sent ${sent()} card [${store.sessionEnded.value?.typed}]"
        }
        assertTrue(card == "sent [] card [earsp]" || card == "sent [orchard:\"pears\"] card [null]" || card == "sent [orchard:\"pears\"] card []", card)
    }

    /** A dialog has come by itself. Enter is Yes there, and nobody has said it. What was typed is in the draft. */
    @Test
    fun `a dialog comes up by itself`() {
        for (soon in listOf(false, true)) {
            var up by mutableStateOf(false); var yes = 0; var got = ""; lateinit var hears: WindowKeys
            inWindow(content = { store ->
                hears = remember { WindowKeys(store, store.scope) { 900f } }
                var v by remember { mutableStateOf(TextFieldValue("")) }
                ComposerFrame(v, { v = it; store.drafts.set("sess:orchard", it.text) }, { "" }, {}, "Interrupt", false, {}, true, {}, wish = store.keyboard, wishKey = "sess:orchard", held = { v.text })
                LaunchedEffect(Unit) { store.keyboard.asks("sess:orchard") }
                if (up) AlertDialog({ up = false }, { TextButton({ yes++; up = false }, Modifier.takesKeyboard()) { Text("Yes") } }, title = { Text("Delete it?") })
            }) {
                fun fast(ps: List<LastPress>) = test.runOnUiThread { ps.forEach { p -> eventsOf(p).forEach { e -> if (!hears.first(e) && !test.scene.sendKeyEvent(e)) hears.then(e) } } }
                frames(40); fast(lastWords("ears")); frames(20); store.keyboard.drawn.soon = if (soon) ({ SwingUtilities.invokeLater(it) }) else null
                fast(listOf(home) + p + enter); test.runOnUiThread { up = true }; frames(40)
                got = "$yes $up ${store.drafts["sess:orchard"].let { if ("p" in it) "whole" else it }}"
            }
            assertEquals("0 true whole", got, "$soon")
        }
    }

    /** What is typed after Escape from Ctrl K is for the box behind it, and a click on another session after it changes nothing about that. */
    @Test
    fun `keys that wait for Ctrl K to go, and a click on another session`() {
        var got = ""
        at.sessions = listOf(ServedWindow.Row("orchard", 7), ServedWindow.Row("meadow", 8))
        at.open {
            store.drafts.set("sess:meadow", "please do not")
            test.runOnUiThread { store.openSession("orchard") }; frames(40)
            at.key(this, Key.K, ctrl = true); frames(20)
            fast(listOf(escape) + lastWords("yes") + enter)
            test.runOnUiThread { store.openSession("meadow") }; frames(80); got = all()
        }
        assertEquals("sent [orchard:\"yes\"] orchard [] meadow [please do not]", got)
    }

    /** The same where the Escape has to wait itself. */
    @Test
    fun `an arrow in Ctrl K, Escape and a message, and a click on another session`() {
        var got = ""
        at.sessions = listOf(ServedWindow.Row("orchard", 7), ServedWindow.Row("meadow", 8))
        at.open {
            store.drafts.set("sess:meadow", "please do not")
            test.runOnUiThread { store.openSession("orchard") }; frames(40)
            at.key(this, Key.K, ctrl = true); frames(20)
            fast(lastWords("mea") + LastPress(Key.DirectionLeft) + escape + lastWords("yes") + LastPress(Key.DirectionLeft) + enter)
            test.runOnUiThread { store.openSession("meadow") }; frames(80); got = all()
        }
        assertEquals("sent [orchard:\"yes\"] orchard [] meadow [please do not]", got)
    }

    /** In a dialog the letter is in its field before its button is pressed. */
    @Test
    fun `a letter after Home in Rename, and a click on its button`() {
        at.sessions = listOf(ServedWindow.Row("orchard", 7), ServedWindow.Row("meadow", 8))
        at.open {
            test.runOnUiThread { store.openSession("orchard") }; frames(40)
            at.menuOf(this, "orchard"); at.inMenu(this, "Rename…"); frames(20)
            fast(listOf(home) + lastWords("p"))
            hears(press()); clicks(hasText("Rename") and hasClickAction() and hasAnyAncestor(isDialog())); frames(40)
            val told = at.did(this).filter { "orchard" in it && "name" in it }
            assertTrue(told.any { "porchard" in it }, "$told")
        }
    }

    /** A held-down key waits once and not a hundred times, and a click after it has one drawing to wait for. */
    @Test
    fun `an arrow held down, and a click`() {
        var many = 0
        goes((1..100).map { LastPress(Key.DirectionRight) } + enter) {
            val draws = store.keyboard.drawn.draws
            test.runOnUiThread { store.keyboard.drawn.draws = { many++; draws(it) }; store.keyboard.drawn.settles() }
        }
        assertTrue(many in 1..201, "$many drawings")
    }

    @Test
    fun `what waits goes once, whoever asks and however often`() {
        assertEquals(sent, goes(p + enter) { test.runOnUiThread { repeat(5) { store.keyboard.drawn.settles() } }; hears(press()); clicks(hasText("meadow") and hasClickAction()) })
    }

    /** Where the window cannot be drawn at that moment, all is as it was: they go with the next drawing. */
    @Test
    fun `a window that cannot be drawn just now`() = assertEquals(sent, goes(p + enter) {
        val draws = store.keyboard.drawn.draws
        test.runOnUiThread { store.keyboard.drawn.draws = { false }; store.keyboard.drawn.settles(); store.keyboard.drawn.draws = draws }
    })
}
