package com.silencelen.huginn.desktop.ui.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is said of closing the window, for each computer it is said on. */
class CloseToTrayWordsTest {
    private val yesNo = listOf(true, false)

    @Test
    fun `nobody is told that nothing notifies them while huginn core does, and nobody the other way round`() {
        for (tray in yesNo) for (installed in yesNo) for (coreTray in yesNo) for (works in yesNo) {
            if (coreTray && !installed) continue // an icon of a core that is not there
            val said = closeToTrayWords(tray, installed, coreTray, works)
            val goesOn = tray && (coreTray || !installed)
            val silent = !goesOn && !coreTray
            assertEquals(silent, "nothing notifies you here until you open it again" in said, said)
            assertEquals(!goesOn, "quits" in said, said)
            if ("working for Huginn" in said) assertTrue(works, said)
        }
    }

    @Test
    fun `with the core's icon there it says who goes on`() =
        assertEquals("Closing the window quits this app. huginn core goes on in the tray and still notifies you here.", closeToTrayWords(false, true, true, true))
}
