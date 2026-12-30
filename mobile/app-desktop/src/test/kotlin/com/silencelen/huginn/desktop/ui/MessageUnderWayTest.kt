package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import com.silencelen.huginn.desktop.View
import kotlin.test.Test
import kotlin.test.assertEquals

/** What becomes of a message while somebody goes on to something else before the server has answered. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class MessageUnderWayTest {
    private val at = ServedWindow()
    private fun WindowRig.fast(ps: List<LastPress>) = test.runOnUiThread { ps.forEach { p -> eventsOf(p).forEach { at.goes(this, it) } } }
    private fun sent() = at.asked.filter { "/keys" in it }.map { it.substringAfter("sessions/").substringBefore("/") + ": " + Regex("\"text\":\"(.*?)\"").find(it)?.groupValues?.get(1) }

    /** "pears" is sent in orchard, and [then] comes before the answer does. */
    private fun WindowRig.goes(then: () -> Unit) {
        test.runOnUiThread { store.openSession("orchard") }; frames(40)
        at.late = 600; fast(lastWords("pears") + LastPress(Key.Enter)); until("the server has it") { sent().isNotEmpty() }
        test.runOnUiThread { then() }; frames(20)
    }

    /** It stood in the box again, and the next Enter sent it twice. */
    @Test
    fun `one that the server has is not in the draft again`() {
        for (then in listOf<WindowRig.() -> Unit>({ store.openView(View.CHATS) }, { store.openView(View.STATUS) }, { store.openChat("c1") }, { store.openSession("meadow") })) at.open {
            goes { then() }
            Thread.sleep(1000); frames(20)
            assertEquals("[orchard: pears] and []", "${sent()} and [${store.drafts["sess:orchard"]}]")
        }
    }

    /** Refused while nobody looked: it is in the draft of the session that it was for, once. */
    @Test
    fun `one that the server refuses is there again`() = at.open {
        at.no = """{"error":"not now"}"""
        goes { store.openView(View.CHATS) }
        until("it has come back") { store.drafts["sess:orchard"].isNotEmpty() }
        assertEquals("[orchard: pears] and [pears]", "${sent()} and [${store.drafts["sess:orchard"]}]")
        assertEquals("“orchard”: Not sent: not now", store.error.value)
    }

    /** Back before the answer, the box is empty and it looks as if it was sent. */
    @Test
    fun `and it is told to somebody who is back by then`() = at.open {
        at.no = """{"error":"not now"}"""
        goes { store.openView(View.CHATS) }
        test.runOnUiThread { store.openSession("orchard") }
        until("it has come back") { store.drafts["sess:orchard"].isNotEmpty() }
        frames(20)
        assertEquals("“orchard”: Not sent: not now", store.error.value)
        assertEquals("[orchard: pears] and [pears]", "${sent()} and [${store.drafts["sess:orchard"]}]")
    }

    /** Whoever stayed reads it over the box, and only there. */
    @Test
    fun `whoever stayed is told over the box`() = at.open {
        at.no = """{"error":"not now"}"""
        goes { }
        until("it is said") { "Not sent: not now" in at.screen(this) }
        assertEquals(null, store.error.value)
    }
}
