package com.silencelen.huginn.ui

import com.silencelen.huginn.data.QueueEditResult
import java.net.ConnectException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The lines about a waiting message, with what the network said behind them. */
class JoinedWordsTest {
    @Test
    fun `a change nobody confirmed says so, and why in a person's words`() {
        val why = LinkWords.of(ConnectException("Failed to connect to /192.0.2.10:8787"), "")
        val said = QueuedEdits.State().failed("m1", why).note?.text.orEmpty()
        assertEquals("It is not known whether this was changed: nothing was confirmed. $why", said)
        assertFalse("192.0.2.10" in said || "Failed" in said, said)
        assertEquals("It is not known whether this was changed: nothing was confirmed.", QueuedEdits.State().failed("m1", null).note?.text)
    }

    @Test
    fun `an answer that is new here is not taken for a yes`() {
        val said = QueuedEdits.noteFor(QueueEditResult(result = "folded", error = "It was folded into the next one."), "Hello").orEmpty()
        assertEquals("It is not known what became of this message. Look at it before you go on. It was folded into the next one.", said)
        assertTrue("!" in QueuedEdits.noteFor(QueueEditResult(result = "not_editable"), "!ls").orEmpty())
    }
}
