package com.silencelen.huginn

import com.silencelen.huginn.ui.AccountNotes
import kotlin.test.Test
import kotlin.test.assertEquals

/** What becomes of the sessions that run when somebody switches the server's account by hand. */
class AccountSwitchWordsTest {
    private val then = "Running sessions stop at one of their next steps, and then ask how to go on."

    @Test
    fun `they stop and ask and do not keep the old account`() {
        assertEquals("Now signed in as second@example.com. $then", AccountNotes.switched("second@example.com"))
        assertEquals("Now signed in as another account. $then", AccountNotes.switched(null))
        assertEquals("Now signed in as another account. $then", AccountNotes.switched(" "))
    }
}
