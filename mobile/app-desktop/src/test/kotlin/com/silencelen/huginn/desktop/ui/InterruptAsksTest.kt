package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.ui.InterruptWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An Interrupt never says no to a question: not from the message box either, where it stands beside a session at work. */
@OptIn(ExperimentalTestApi::class)
class InterruptAsksTest {
    private val at = ServedWindow()
    private val asks = """{"reason":"asking","error":"'orchard' waits for an answer. Nothing was pressed."}"""
    private val question = """{"width":80,"height":24,"lines":[],"questions":[{"id":"q1","kind":"permission","toolName":"Bash","fingerprint":"fp","since":1,"bound":true,"input":{"command":"ls"}}]}"""
    private val still = """{"width":80,"height":24,"lines":[]}"""
    private fun WindowRig.opened(name: String = "orchard") { store.presence.setVisible(true); test.runOnUiThread { store.openSession(name) }; frames(30) }
    private fun WindowRig.interrupts() = at.presses(this, (hasContentDescription("Interrupt") or hasText("Interrupt")) and hasClickAction())
    private fun WindowRig.tab(word: String) = at.presses(this, hasText(word) and hasClickAction())
    private fun keys(of: WindowRig) = at.did(of).filter { "/keys" in it }
    private val pressed = """POST /v1/sessions/orchard/keys?createdAt=7 {"keys":["Escape"]}"""
    private val carefully = """POST /v1/sessions/orchard/keys?createdAt=7 {"keys":["Escape"],"unlessAsking":true}"""

    @Test
    fun `the message box's Interrupt presses nothing at a question that has just come up`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7, "running"), ServedWindow.Row("meadow")); pane = still; no = asks
        open {
            opened(); interrupts()
            assertEquals(listOf(carefully), keys(this))
            assertTrue(question(this) && InterruptWords.ASKS in screen(this), screen(this))
            no = null
            inDialog(this, InterruptWords.ESC)
            assertEquals(listOf(carefully, pressed), keys(this), "and stops it all the same for whoever says so")
            assertFalse(question(this))
        }
    }

    @Test
    fun `it stops a session that only works at once, also with a server that does not know the word`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7, "running")); pane = still
        open { opened(); interrupts(); assertEquals(listOf(carefully), keys(this)); assertFalse(question(this), screen(this)) }
    }

    /** An older server presses whatever it is told: what this app sees itself comes first. */
    @Test
    fun `a question that this window shows is asked about before anything is sent`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7, "running")); pane = question
        open {
            opened(); until("the question's card") { "ls" in screen(this) }
            interrupts()
            assertEquals(emptyList(), keys(this)); assertTrue(question(this), screen(this))
        }
    }

    @Test
    fun `from the Overview it leads to the question and presses nothing`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7, "attention"), ServedWindow.Row("meadow")); pane = question
        open {
            opened(); until("the question's card") { "ls" in screen(this) }
            tab("Overview"); frames(20)
            presses(this, hasContentDescription("More for this session")); inMenu(this, "Interrupt (Esc)")
            assertTrue(question(this), screen(this))
            inDialog(this, InterruptWords.SHOW); frames(20)
            assertFalse(question(this)); assertEquals(emptyList(), keys(this))
            assertEquals("orchard", store.sessionName.value); assertEquals(null, store.questionWanted.value)
            assertTrue(test.onAllNodes(hasText("ls", substring = true)).fetchSemanticsNodes().isNotEmpty(), screen(this))
        }
    }

    @Test
    fun `from the list it opens the session that asks, and Escape leaves everything as it is`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7, "attention"), ServedWindow.Row("meadow")); pane = still
        open {
            opened("meadow"); menuOf(this, "orchard"); inMenu(this, "Interrupt (Esc)")
            key(this, androidx.compose.ui.input.key.Key.Escape); frames(10)
            assertFalse(question(this)); assertEquals("meadow", store.sessionName.value)
            menuOf(this, "orchard"); inMenu(this, "Interrupt (Esc)"); inDialog(this, InterruptWords.SHOW); frames(20)
            assertEquals("orchard", store.sessionName.value); assertEquals(View.SESSIONS, store.view.value)
            assertEquals(emptyList(), keys(this))
        }
    }

    // ------------------------------------------------------------ the card's time

    @Test
    fun `a request for a new session says how long it waits, and goes on saying it`() = with(at) {
        sessions = listOf(ServedWindow.Row("orchard", 7, "attention"))
        pane = """{"width":80,"height":24,"lines":[],"questions":[{"id":"sq-1","kind":"session","toolName":"start_session","fingerprint":"fp","since":1,"bound":true,"expiresAt":${com.silencelen.huginn.data.ServerClock.app.nowMs() + 75_000},"input":{"prompt":"count the pears","cwd":"/srv/orchard"}}]}"""
        open {
            opened(); until("its time") { "expires in " in screen(this) }
            // It goes on by itself, without anything new from the server. A slow machine may be past the first of these words by now.
            val end = System.nanoTime() + 60_000_000_000
            while ("expires in under a minute" !in screen(this) && System.nanoTime() < end) { Thread.sleep(200); test.mainClock.advanceTimeBy(15_000) }
            assertTrue("expires in under a minute" in screen(this), screen(this))
        }
    }
}
