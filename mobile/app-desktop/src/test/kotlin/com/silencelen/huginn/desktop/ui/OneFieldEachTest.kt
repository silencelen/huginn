package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import com.silencelen.huginn.data.Scratchpad
import com.silencelen.huginn.data.ScratchpadSaver
import com.silencelen.huginn.ui.ScratchpadEditorView
import kotlin.test.Test
import kotlin.test.assertEquals

/** Whatever one can go from to another of its kind has a field of its own: undo, the caret and a message on its way are of that alone. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class OneFieldEachTest {
    private val at = ServedWindow()
    private fun WindowRig.fast(ps: List<LastPress>) = test.runOnUiThread { ps.forEach { p -> eventsOf(p).forEach { at.goes(this, it) } } }
    private fun WindowRig.focused() = test.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull { it.config.getOrNull(SemanticsProperties.EditableText) != null }?.config?.get(SemanticsProperties.EditableText)?.text

    /** Undo in a page brought the page before into it, and that was saved. */
    @Test
    fun `Ctrl Z in a page is for that page, and whoever was writing in the one before goes on in it`() {
        val pages = mutableListOf(Scratchpad(id = "p", name = "Pears", content = "one"), Scratchpad(id = "q", name = "Plums", content = "two"))
        var open by mutableStateOf(pages[0])
        inWindow(content = { ScratchpadEditorView(open, pages, ScratchpadSaver.State.IDLE, null, { w -> open = open.copy(content = w); pages.replaceAll { if (it.id == open.id) open else it } }, {}, {}, onSendHere = {}) }) {
            test.onAllNodes(hasSetTextAction()).onFirst().performMouseInput { click() }; frames(10)
            type("X"); frames(10); assertEquals(true, "X" in pages[0].content)
            test.runOnUiThread { open = pages[1] }; frames(20)
            press(Key.Z, ctrl = true); frames(10); assertEquals("two", pages[1].content, "the other page is as it was")
            type("Y"); frames(10); assertEquals("twoY", pages[1].content, "the keyboard is in it, at its end")
            press(Key.Z, ctrl = true); frames(10); assertEquals("two", pages[1].content, "its own undo works")
        }
    }

    /** One that nobody was writing in takes the keyboard from nobody. */
    @Test
    fun `another page does not take the keyboard`() {
        var open by mutableStateOf(Scratchpad(id = "p", name = "Pears", content = "one"))
        inWindow(content = { ScratchpadEditorView(open, listOf(open), ScratchpadSaver.State.IDLE, null, { open = open.copy(content = it) }, {}, {}, onSendHere = {}) }) {
            test.runOnUiThread { open = Scratchpad(id = "q", name = "Plums", content = "two") }; frames(20)
            assertEquals(null, focused())
        }
    }

    /** A message on its way as somebody goes to another session, and it is refused: it is back in the draft of its own session and nowhere else. */
    @Test
    fun `a message that comes back after one has gone to another session`() {
        at.sessions = listOf(ServedWindow.Row("orchard", 7), ServedWindow.Row("meadow", 8)); at.no = """{"error":"not now"}"""
        at.open {
            store.drafts.set("sess:meadow", "please do not")
            test.runOnUiThread { store.openSession("orchard") }; frames(40)
            fast(lastWords("pears") + LastPress(Key.Enter)); test.runOnUiThread { store.openSession("meadow") }
            until("it is back") { store.drafts["sess:orchard"] == "pears" }; frames(60)
            assertEquals("pears / please do not", "${store.drafts["sess:orchard"]} / ${store.drafts["sess:meadow"]}"); assertEquals("please do not", focused())
            fast(lastWords("X")); frames(10); assertEquals("please do notX", store.drafts["sess:meadow"])
            test.runOnUiThread { store.openSession("orchard") }; frames(60); assertEquals("pears", focused())
        }
    }

    /** What was half written before a message was fetched back is not gone when one comes back to that session. */
    @Test
    fun `a message fetched back, another session, and back again`() {
        at.sessions = listOf(ServedWindow.Row("orchard", 7), ServedWindow.Row("meadow", 8))
        at.open {
            test.runOnUiThread { store.openSession("orchard") }; frames(40)
            fast(lastWords("first") + LastPress(Key.Enter)); frames(30); fast(lastWords("half")); frames(10)
            fast(listOf(LastPress(Key.MoveHome), LastPress(Key.DirectionUp))); frames(20); assertEquals("first", focused())
            test.runOnUiThread { store.openSession("meadow") }; frames(60); fast(listOf(LastPress(Key.Escape))); frames(10); assertEquals("", store.drafts["sess:meadow"])
            test.runOnUiThread { store.openSession("orchard") }; frames(60); assertEquals("first", focused())
            fast(listOf(LastPress(Key.DirectionDown))); frames(20); assertEquals("half", focused())
            // Where nothing was half written, the arrow up begins with the newest one each time.
            store.drafts.set("sess:orchard", ""); frames(10); fast(lastWords("second") + LastPress(Key.Enter)); frames(30)
            fast(listOf(LastPress(Key.DirectionUp))); frames(20); assertEquals("second", focused())
            test.runOnUiThread { store.openSession("meadow") }; frames(60); store.drafts.set("sess:orchard", ""); test.runOnUiThread { store.openSession("orchard") }; frames(60)
            fast(listOf(LastPress(Key.DirectionUp))); frames(20); assertEquals("second", focused())
        }
    }

    /** The caret is at the end of each, and the keyboard is there, also after many a change in a row. */
    @Test
    fun `there and back again, by the list and by a step in it`() {
        at.sessions = listOf(ServedWindow.Row("orchard", 7), ServedWindow.Row("meadow", 8))
        at.open {
            store.drafts.set("sess:orchard", "pears"); store.drafts.set("sess:meadow", "plums")
            test.runOnUiThread { store.openSession("orchard") }; frames(40)
            repeat(5) { at.presses(this, hasText(if (it % 2 == 0) "meadow" else "orchard") and hasClickAction()); frames(1) }; frames(40)
            fast(lastWords("X")); frames(20)
            assertEquals("pears / plumsX", "${store.drafts["sess:orchard"]} / ${store.drafts["sess:meadow"]}")
            test.runOnUiThread { store.stepList(-1) }; frames(40)
            fast(lastWords("Y")); frames(20)
            assertEquals("pearsY / plumsX", "${store.drafts["sess:orchard"]} / ${store.drafts["sess:meadow"]}")
        }
    }
}
