package com.silencelen.huginn.ui

import com.silencelen.huginn.data.HeadroomSettings
import com.silencelen.huginn.data.ModelChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the program calls things inside is never what a person reads. */
class PlainNamesTest {
    @Test
    fun aModelTheListDoesNotKnowIsCalledAsPeopleCallIt() {
        assertEquals("Haiku 4.5", ModelLabels.model("claude-haiku-4-5-20251001"))
        assertEquals("Opus 5.6", ModelLabels.model("claude-opus-5-6", listOf(ModelChoice(id = "claude-fable-5", display = "Fable 5"))))
        assertEquals("Fable 5 (1M)", ModelLabels.model("claude-fable-5", listOf(ModelChoice(id = "claude-fable-5", display = "Fable 5 (1M)"))))
        assertEquals("Opus 4.8", ModelLabels.model("Opus 4.8"))
    }

    @Test
    fun aLevelThatDoesNotFitIsNamedByTheWordsBesideItsSlider() {
        val said = HeadroomForm.problems(HeadroomSettings(headsUpPct = 0, ladderPct = 0, ladderUpBelowPct = 0, stopPct = 0, stopFablePct = 0, clearBelowPct = 0))
        assertTrue(said.size >= 6)
        for (p in said) assertFalse(Regex("[a-z][A-Z]|Pct").containsMatchIn(p.message), p.message)
        for (f in listOf("headsUpPct", "ladderPct", "ladderUpBelowPct", "stopPct", "stopFablePct", "clearBelowPct"))
            assertTrue(said.any { it.field == f && it.message.startsWith(HeadroomForm.label(f)) }, f)
    }

    @Test
    fun aFamilyIsWrittenAsANameIs() {
        assertEquals("Fable", HeadroomForm.family("fable"))
        assertEquals("", HeadroomForm.family(""))
    }
}
