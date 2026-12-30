package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import com.silencelen.huginn.ui.InterruptWords
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The app's own boxes and dialogs: what somebody has written in one is not changed by what they do in another. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeysLastBoxesTest {
    private val at = ServedWindow()
    private fun WindowRig.fast(vararg ps: LastPress) = test.runOnUiThread { ps.forEach { p -> eventsOf(p).forEach { at.goes(this, it) } } }
    private fun WindowRig.fast(w: String) = fast(*lastWords(w).toTypedArray())
    private fun WindowRig.focused() = test.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull { it.config.getOrNull(SemanticsProperties.EditableText) != null }?.config
    private fun WindowRig.box() = focused()?.get(SemanticsProperties.EditableText)?.text
    private fun WindowRig.caret() = focused()?.getOrNull(SemanticsProperties.TextSelectionRange)
    private fun WindowRig.opened(name: String) { test.runOnUiThread { store.openSession(name) }; frames(40) }
    private val home = LastPress(Key.MoveHome); private val all = LastPress(Key.A, ctrl = true); private val enter = LastPress(Key.Enter)
    private fun keys(of: WindowRig) = at.did(of).filter { "/keys" in it }

    // ---------------------------------------------------------- the session's box, fast and slow

    private fun says(keys: List<LastPress>, gap: () -> Int): String {
        var got = ""
        at.sessions = listOf(ServedWindow.Row("orchard", 7))
        at.open {
            opened("orchard")
            for (p in keys) for (e in eventsOf(p)) { test.runOnUiThread { at.goes(this, e) }; val n = gap(); if (n > 0) frames(n) }
            frames(keys.size * 6 + 40)
            got = "${box()} ${caret()} ${keys(this).map { it.substringAfter("\"text\":").substringBefore(",\"keys") }}"
        }
        return got
    }

    @Test
    fun `any keys in the session's message box`() {
        val some = listOf(
            LastPress(Key.DirectionLeft), LastPress(Key.DirectionUp), LastPress(Key.DirectionDown), home, LastPress(Key.MoveEnd), LastPress(Key.Backspace), LastPress(Key.Backspace), LastPress(Key.Delete),
            enter, enter, LastPress(Key.Enter, shift = true), LastPress(Key.DirectionLeft, ctrl = true), LastPress(Key.Backspace, ctrl = true), LastPress(Key.DirectionLeft, shift = true), all, LastPress(Key.Tab, ctrl = true),
        )
        val wrong = (1..14).mapNotNull { seed ->
            val dice = Random(seed); val r = Random(seed + 1000)
            val keys = List(22) { if (dice.nextInt(5) > 1) lastWords(('a'..'z').random(dice).toString()) else listOf(some.random(dice)) }.flatten()
            val right = says(keys) { 6 }; val got = says(keys) { if (seed % 2 == 0) 0 else r.nextInt(3) }
            "$seed: $keys\n   slowly [$right]\n   got    [$got]".takeIf { right != got }
        }
        assertEquals("", wrong.joinToString("\n"), "${wrong.size} of 14")
    }

    // ---------------------------------------------------------- Interrupt

    private val asks = """{"reason":"asking","error":"'orchard' waits for an answer. Nothing was pressed."}"""
    private val still = """{"width":80,"height":24,"lines":[]}"""

    @Test
    fun `somebody who goes on typing as the question comes up says nothing to it`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7, "running"), ServedWindow.Row("meadow")); pane = still; no = asks
        open {
            store.presence.setVisible(true); opened("orchard")
            presses(this, (hasContentDescription("Interrupt") or hasText("Interrupt")) and hasClickAction())
            keys(this); assertTrue(question(this) && InterruptWords.ASKS in screen(this), screen(this))
            no = null
            fast("no, take the pears"); frames(6); fast(enter, LastPress(Key.Tab), LastPress(Key.Spacebar, ' ')); frames(10)
            assertEquals(1, keys(this).size, "$asked")
        }
    }

    @Test
    fun `a question that has gone meanwhile is not answered with Esc by the old dialog`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7, "attention"), ServedWindow.Row("meadow")); pane = still
        open {
            opened("meadow"); menuOf(this, "orchard"); inMenu(this, "Interrupt (Esc)"); assertTrue(question(this))
            sessions = listOf(ServedWindow.Row("orchard", 9, "running"), ServedWindow.Row("meadow")); news(this); frames(20)
            assertFalse(question(this), "it was about the session that has ended: ${screen(this)}")
            assertEquals(emptyList(), keys(this))
        }
    }

    @Test
    fun `the question of a session that has gone is not looked for in the next one of its name`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7, "attention"), ServedWindow.Row("meadow")); pane = still
        open {
            opened("meadow"); menuOf(this, "orchard"); inMenu(this, "Interrupt (Esc)"); assertTrue(question(this))
            sessions = listOf(ServedWindow.Row("meadow"))
            inDialog(this, InterruptWords.SHOW); frames(40)
            assertEquals(null, store.questionWanted.value, "${store.sessionName.value}; ${screen(this).take(400)}")
        }
    }

    // ---------------------------------------------------------- dialogs with fields

    /** Escape in Rename, and on with the message behind it: at one drawing for each event, as on a slow computer, and quickly. */
    @Test
    fun `what is typed after Escape in a dialog is for the message behind it`() {
        fun got(gap: Int): String {
            var got = ""
            at.open {
                opened("orchard"); fast("half "); frames(20)
                at.menuOf(this, "orchard"); at.inMenu(this, "Rename…"); frames(20)
                for (p in lastWords("ab") + home + LastPress(Key.Escape) + lastWords("cdefgh")) for (e in eventsOf(p)) { test.runOnUiThread { at.goes(this, e) }; if (gap > 0) frames(gap) }
                frames(60); got = store.drafts["sess:orchard"]
            }
            return got
        }
        assertEquals(got(6), got(1), "one drawing for each event")
    }
}
