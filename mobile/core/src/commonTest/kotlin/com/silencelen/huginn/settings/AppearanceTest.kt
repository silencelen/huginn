package com.silencelen.huginn.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppearanceTest {

    @Test
    fun whoeverNeverChoseHasWhatTheMachineHas() {
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.of(null))
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.of(""))
        assertTrue(ThemeChoice.SYSTEM.dark(systemDark = true))
        assertFalse(ThemeChoice.SYSTEM.dark(systemDark = false))
    }

    @Test
    fun aChoiceHoldsWhateverTheMachineIs() {
        for (system in listOf(true, false)) {
            assertTrue(ThemeChoice.DARK.dark(system))
            assertFalse(ThemeChoice.LIGHT.dark(system))
        }
    }

    /** A file from a newer version names a look that this one does not have. */
    @Test
    fun aWordNobodyKnowsIsTheMachines() {
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.of("sepia"))
        for (c in ThemeChoice.entries) assertEquals(c, ThemeChoice.of(c.word))
        assertEquals(ThemeChoice.LIGHT, ThemeChoice.of(" Light "))
    }

    @Test
    fun theSizeGoesInSmallStepsAndStaysInItsBounds() {
        var p = TextSize.LEAST
        val up = buildList { while (true) { add(p); val next = TextSize.larger(p); if (next == p) break; p = next } }
        assertEquals((85..150 step 5).toList(), up)
        assertEquals(up.reversed(), buildList { while (true) { add(p); val next = TextSize.smaller(p); if (next == p) break; p = next } })
    }

    /** Written by hand, or by a version with other steps. */
    @Test
    fun aNumberFromElsewhereIsBroughtToAStep() {
        assertEquals(150, TextSize.of(Int.MAX_VALUE))
        assertEquals(85, TextSize.of(Int.MIN_VALUE))
        assertEquals(85, TextSize.of(0))
        assertEquals(110, TextSize.of(112))
        assertEquals(115, TextSize.of(113))
        assertEquals(1f, TextSize.scale(100))
        assertEquals(1.5f, TextSize.scale(4000))
    }

    @Test
    fun theThemeIsAChoiceOnBothAndTheTextSizeOnTheDesktop() {
        assertEquals(Surface.BOTH, SettingsCatalog.item("appearance.theme")?.surface)
        // A phone has Android's own text size, and one of the terminal's.
        assertEquals(Surface.DESKTOP, SettingsCatalog.item("appearance.text-size")?.surface)
        assertEquals("appearance.theme", SettingsSearch.hits("dark", SettingsProbe(), Surface.PHONE).first().item.id)
    }
}
