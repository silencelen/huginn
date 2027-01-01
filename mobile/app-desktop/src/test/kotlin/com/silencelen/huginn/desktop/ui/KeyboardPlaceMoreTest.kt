package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import com.silencelen.huginn.data.Round
import com.silencelen.huginn.desktop.RoundEdits
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.hearsKeys
import java.awt.Canvas
import java.awt.Container
import java.awt.Panel
import java.awt.event.KeyAdapter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The same as [KeyboardPlaceTest], by somebody in a hurry, and with a server that answers in between. */
@OptIn(ExperimentalTestApi::class)
class KeyboardPlaceMoreTest {
    private val at = ServedWindow()
    private fun WindowRig.field(): String? = test.onAllNodes(isFocused()).fetchSemanticsNodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }
    private fun WindowRig.click(what: String) = test.onAllNodes(hasText(what) and hasClickAction()).onFirst().performMouseInput { click() }

    @Test
    fun `opened and closed again quickly, and opened once more, with the lists coming in between`() = with(at) {
        open(View.ROUNDS) {
            repeat(3) { n ->
                click("New round"); says(this, "ab"); news(this); says(this, "c"); frames(6)
                assertEquals("abc".repeat(n + 1), field()); key(this, Key.Escape); assertEquals(View.ROUNDS, store.view.value)
            }
            store.openView(View.APPS); frames(8)
            click("Add an app"); says(this, "pe"); key(this, Key.Escape, drawn = 0); frames(20)
            assertTrue(!question(this), "Escape is for the dialog that was coming up"); assertEquals(View.APPS, store.view.value)
            click("Add an app"); news(this); says(this, "plum"); frames(8); assertEquals("plum", field())
        }
    }

    @Test
    fun `a round that is saved after somebody has left it is saved once, and what the server refuses is there still`() = with(at) {
        // Each has its answer once they have left: with a quick one the page says it, which is right and another thing.
        val left = List(2) { CountDownLatch(1) }; val saves = AtomicInteger()
        answers = { what, _, _ -> if (what == "POST /v1/rounds") left[saves.getAndIncrement()].await(); null }
        open(View.ROUNDS, androidx.compose.ui.geometry.Size(1300f, 1500f)) {
            click("New round"); says(this, "pears"); key(this, Key.Tab); says(this, "count"); frames(4)
            click("Create"); key(this, Key.Escape); left[0].countDown()
            until("the answer") { asked.any { it.startsWith("POST /v1/rounds") } && store.error.value != null }
            assertEquals(1, asked.count { it.startsWith("POST /v1/rounds") })
            click("New round"); frames(8); assertEquals("pears", field())
            more["POST /v1/rounds"] = """{"id":"r1","title":"pears"}"""
            click("Create"); key(this, Key.Escape); left[1].countDown()
            until("the round") { asked.count { it.startsWith("POST /v1/rounds") } == 2 }
            repeat(20) { frames(2); Thread.sleep(5) }
            if (store.roundEdits.open == null) store.roundEdits.opens(null, null)
            assertEquals("", store.roundEdits.open?.draft?.title)
        }
    }

    @Test
    fun `the name of an app that is there is gone on with at its end`() = with(at) {
        more["GET /v1/apps"] = """{"apps":[{"id":"a1","name":"Pears","url":"http://app.example.net/"}]}"""
        open(View.APPS) {
            runBlocking { store.refreshApps() }; frames(8)
            presses(this, hasText("Edit") and hasClickAction()); says(this, " two"); frames(8)
            assertEquals("Pears two", field())
        }
    }

    @Test
    fun `an answer that is late is for the round it was asked about`() {
        val edits = RoundEdits(); val a = Round(id = "a", title = "A"); val b = Round(id = "b", title = "B")
        edits.opens(a, null); val first = edits.open!!; first.draft = first.draft.copy(title = "AA"); first.saving = true
        edits.opens(b, null); edits.ends(first); assertSame("b", edits.open?.round?.id)
        edits.opens(a, null); assertEquals("A", edits.open?.draft?.title)
        edits.clear(); assertNull(edits.open); assertEquals(false, edits.leaves())
    }

    @Test
    fun `whoever leaves the attach menu with Escape is still at the paperclip`() = with(at) {
        more["GET /v1/scratchpads"] = """{"pads":[{"id":"main","name":"Main","main":true},{"id":"p1","name":"Orchard plan"}]}"""
        open {
            runBlocking { store.refreshPads() }; click("orchard"); frames(20)
            presses(this, hasContentDescription("Attach") and hasClickAction()); key(this, Key.Escape); frames(8)
            assertEquals("orchard", store.sessionName.value); assertNull(field())
        }
    }

    @Test
    fun `the keyboard goes to what hears keys in the window and never to the window`() {
        val ear = Canvas().apply { addKeyListener(object : KeyAdapter() {}) }
        val window = Container().apply { add(Panel().apply { add(Canvas()) }); add(Panel().apply { isVisible = false; add(Canvas().apply { addKeyListener(object : KeyAdapter() {}) }) }); add(Panel().apply { add(Panel().apply { add(ear) }) }) }
        assertSame(ear, hearsKeys(window)); assertNull(hearsKeys(Container()))
    }
}
