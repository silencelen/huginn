package com.silencelen.huginn

import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.ThemeChoice
import com.silencelen.huginn.ui.settings.PhoneSettingsFacts
import com.silencelen.huginn.ui.settings.phoneSummary
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

/** The drawer's line says what was chosen, and nothing where the phone decides. */
class ThemeChoicePhoneTest {
    private val drawer = SettingsCatalog.category("appearance")!!

    @Test
    fun `the drawer says light or dark once somebody has chosen`() {
        assertNull(phoneSummary(drawer, PhoneSettingsFacts()))
        assertEquals("light", phoneSummary(drawer, PhoneSettingsFacts(theme = ThemeChoice.LIGHT)))
        assertEquals("dark · terminal text 11 sp", phoneSummary(drawer, PhoneSettingsFacts(theme = ThemeChoice.DARK, fontScale = 11f)))
        assertEquals("terminal text 11 sp", phoneSummary(drawer, PhoneSettingsFacts(fontScale = 11f)))
    }
}
