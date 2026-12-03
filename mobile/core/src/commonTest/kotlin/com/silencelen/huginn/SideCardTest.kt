package com.silencelen.huginn

import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.SideDismiss
import com.silencelen.huginn.data.SideQuestion
import com.silencelen.huginn.ui.SideCard
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A side question (`/btw`) on /screen and the card's rules: appd's `side` field
 * decoded as appd 3.26-and-later sends it, nothing from an older appd, and what
 * each Dismiss answer does to the card.
 */
class SideCardTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    // The shape routes-side-question.test.js reads off a pane drawing full-answered-100x40.
    private val withSide = """{"width":100,"height":40,"lines":["x"],"hash":"h",""" +
        """"side":{"id":"btw-1a2b","question":"what is two plus two? answer in one short sentence",""" +
        """"answer":"Two plus two is four.","answering":false,"cut":false,"later":1},"spinner":null}"""

    @Test
    fun `the side field decodes, unknown keys and all`() {
        val s = json.decodeFromString<Screen>(withSide).side
        assertEquals("btw-1a2b", s?.id)
        assertEquals("Two plus two is four.", s?.answer)
        assertFalse(s!!.cut)
    }

    @Test
    fun `an older appd sends no side, and no card is drawn`() {
        val s = json.decodeFromString<Screen>("""{"width":100,"height":40,"lines":["x"],"hash":"h"}""")
        assertNull(s.side)
        assertNull(SideCard.shown(s.side, null))
    }

    @Test
    fun `the card follows the pane, and a dismissed id stays hidden only while that overlay is drawn`() {
        val a = SideQuestion(id = "a", question = "q")
        val b = SideQuestion(id = "b", question = "q2")
        assertEquals(a, SideCard.shown(a, null))
        assertNull(SideCard.shown(a, "a"))
        assertEquals(b, SideCard.shown(b, "a"))
        assertNull(SideCard.shown(SideQuestion(id = ""), null))
        assertEquals("a", SideCard.keepHidden("a", a))
        assertNull(SideCard.keepHidden("a", b))
        assertNull(SideCard.keepHidden("a", null))
    }

    @Test
    fun `what each Dismiss answer does`() {
        val closed = SideDismiss(ok = true, sent = true, closed = true)
        val stillUp = SideDismiss(ok = true, sent = true, closed = false)
        val gone = SideDismiss(reason = "gone")
        val pending = SideDismiss(reason = "pending")
        val changed = SideDismiss(reason = "changed", side = SideQuestion(id = "b"))
        assertTrue(SideCard.hides(closed))
        assertTrue(SideCard.hides(gone))
        assertFalse(SideCard.hides(stillUp))
        assertFalse(SideCard.hides(pending))
        assertFalse(SideCard.hides(changed))
        assertNull(SideCard.note(closed))
        assertNull(SideCard.note(gone))
        assertEquals(SideCard.NOT_CLOSED, SideCard.note(stillUp))
        assertEquals(SideCard.PENDING, SideCard.note(pending))
        assertEquals(SideCard.CHANGED, SideCard.note(changed))
        assertEquals(SideCard.FAILED, SideCard.note(SideDismiss(reason = "failed")))
    }

    @Test
    fun `a 409 body decodes as an answer`() {
        val r = json.decodeFromString<SideDismiss>(
            """{"ok":false,"reason":"changed","error":"the session shows a different side question now",""" +
                """"side":{"id":"btw-9","question":"what is the capital of France? one word","answer":"Paris"}}""",
        )
        assertEquals("changed", r.reason)
        assertEquals("btw-9", r.side?.id)
    }
}
