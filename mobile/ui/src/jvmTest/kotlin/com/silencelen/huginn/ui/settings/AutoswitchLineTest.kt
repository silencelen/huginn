package com.silencelen.huginn.ui.settings

import com.silencelen.huginn.data.Autoswitch
import com.silencelen.huginn.data.AutoswitchEvent
import kotlin.test.Test
import kotlin.test.assertEquals

/** One line for the switching of accounts, in one voice whatever there is to say. */
class AutoswitchLineTest {
    @Test
    fun `it always begins the same, and counts one account as one`() {
        val moved = AutoswitchEvent(fromEmail = "alex@example.net", fromPercent = 96, toEmail = "sam@example.net", toPercent = 12)
        assertEquals("Switches by itself: not known yet", autoswitchLine(null))
        assertEquals("Switches by itself: no. An account that is used up stays the active one.", autoswitchLine(Autoswitch()))
        assertEquals("Switches by itself: yes · 1 account · not switched yet", autoswitchLine(Autoswitch(enabled = true, accounts = 1)))
        assertEquals("Switches by itself: yes · 3 accounts · last from alex@example.net (96% used) to sam@example.net (12% used)", autoswitchLine(Autoswitch(enabled = true, accounts = 3, last = moved)))
        assertEquals("Switches by itself: yes · 2 accounts · last from an unknown account (96% used) to sam@example.net (12% used)", autoswitchLine(Autoswitch(enabled = true, accounts = 2, last = moved.copy(fromEmail = null))))
    }
}
