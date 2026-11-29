package com.silencelen.huginn.ui.settings

import com.silencelen.huginn.settings.PermissionAnswer
import com.silencelen.huginn.settings.PhoneSetupFacts
import com.silencelen.huginn.settings.PhoneSetupFlow
import com.silencelen.huginn.settings.PhoneSetupState
import com.silencelen.huginn.settings.PhoneSetupStep
import com.silencelen.huginn.settings.PhoneStepStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the phone's first-run frame SAYS, asserted without rendering it.
 *
 * The failures here are all quiet ones: a denied step whose biggest button
 * re-opens the prompt (the loop), a denied step that says nothing about what it
 * costs, a skip offered on the one step that has no "not now", and a string that
 * ships a private address the store's scan reads as an endpoint.
 */
class PhoneSetupScaffoldTest {

    private val live = PhoneSetupFacts(sdkInt = 34, serverConfigured = true, notifyGranted = false, batteryExempt = false, micGranted = false)

    private fun at(step: PhoneSetupStep, status: PhoneStepStatus? = null): PhoneSetupState {
        var s = PhoneSetupFlow.withLive(PhoneSetupState(), live)
        s = PhoneSetupFlow.open(s, step)
        if (status != null) s = s.copy(results = s.results + (step to status))
        return s
    }

    @Test
    fun anUnaskedPermissionsPrimaryIsTheAsk() {
        for (step in PhoneSetupFlow.PERMISSIONS) {
            val s = at(step)
            assertEquals("Allow", PhoneSetupRules.primaryLabel(s), "$step")
            assertTrue(PhoneSetupFlow.primaryAsks(s))
        }
    }

    @Test
    fun aDeniedStepsPrimaryMovesOnAndItsConsequenceIsSaid() {
        val s = PhoneSetupFlow.answer(at(PhoneSetupStep.NOTIFY), PhoneSetupStep.NOTIFY, PermissionAnswer.DENIED_FOR_GOOD)
        assertEquals("Next", PhoneSetupRules.primaryLabel(s))
        assertFalse(PhoneSetupFlow.primaryAsks(s))
        assertNull(PhoneSetupRules.askLabel(s, PhoneSetupStep.NOTIFY), "no second prompt once the system will not show one")
        assertTrue(PhoneSetupRules.showsSystemSettings(s, PhoneSetupStep.NOTIFY))
        assertEquals("not allowed. You won't get alerts.", PhoneSetupRules.stateWords(PhoneSetupStep.NOTIFY, s.statusOf(PhoneSetupStep.NOTIFY)))
        assertEquals(SetupTone.DECLINED, PhoneSetupRules.toneOf(s.statusOf(PhoneSetupStep.NOTIFY)))
    }

    @Test
    fun aFirstDenialOffersOneMoreAskOnAPressNotOnThePrimary() {
        val s = PhoneSetupFlow.answer(at(PhoneSetupStep.MIC), PhoneSetupStep.MIC, PermissionAnswer.DENIED)
        assertEquals("Done", PhoneSetupRules.primaryLabel(s), "MIC is the last step")
        assertEquals("Ask again", PhoneSetupRules.askLabel(s, PhoneSetupStep.MIC))
        assertTrue(PhoneSetupRules.showsSystemSettings(s, PhoneSetupStep.MIC))
    }

    @Test
    fun aSkippedStepOnARerunOffersTheGrant() {
        val s = at(PhoneSetupStep.MIC, PhoneStepStatus.Skipped)
        assertEquals("Allow", PhoneSetupRules.askLabel(s, PhoneSetupStep.MIC))
        assertEquals("skipped", PhoneSetupRules.stateWords(PhoneSetupStep.MIC, PhoneStepStatus.Skipped))
        assertFalse(PhoneSetupRules.showsSystemSettings(s, PhoneSetupStep.MIC))
    }

    @Test
    fun connectHasNoSkipAndAFailureSaysTryAgain() {
        val fresh = PhoneSetupFlow.start(null, live.copy(serverConfigured = false))
        assertFalse(PhoneSetupRules.canSkip(fresh))
        assertEquals("Connect", PhoneSetupRules.primaryLabel(fresh))
        val failed = PhoneSetupFlow.connectFailed(fresh, "Rejected by huginn")
        assertEquals("Try again", PhoneSetupRules.primaryLabel(failed))
        assertFalse(PhoneSetupRules.canSkip(failed))
        assertEquals("Rejected by huginn", PhoneSetupRules.stateWords(PhoneSetupStep.CONNECT, failed.statusOf(PhoneSetupStep.CONNECT)))
        assertEquals(SetupTone.REFUSED, PhoneSetupRules.toneOf(failed.statusOf(PhoneSetupStep.CONNECT)))
    }

    @Test
    fun theMicIsExplicitlySkippable() {
        val s = at(PhoneSetupStep.MIC)
        assertTrue(PhoneSetupRules.canSkip(s))
        assertEquals("Skip for now", PhoneSetupRules.SKIP)
    }

    @Test
    fun theFinishCardsPrimaryIsTheOneWayOut() {
        val s = PhoneSetupState(finished = true)
        assertEquals(PhoneSetupRules.CLOSE, PhoneSetupRules.primaryLabel(s))
        assertFalse(PhoneSetupRules.showsCloseButton(s))
        assertTrue(PhoneSetupRules.showsCloseButton(at(PhoneSetupStep.CLAUDE)))
    }

    @Test
    fun everyStepHasItsWords() {
        for (step in PhoneSetupFlow.STEPS) {
            assertTrue(PhoneSetupRules.title(step).isNotBlank())
            assertTrue(PhoneSetupRules.blurb(step).isNotBlank())
            assertTrue(PhoneSetupRules.railLabel(step).isNotBlank())
        }
    }

    @Test
    fun theRailIsOneEntryPerStepWithTheCurrentMarked() {
        val s = at(PhoneSetupStep.BATTERY)
        val rail = PhoneSetupRules.rail(s)
        assertEquals(PhoneSetupFlow.STEPS, rail.map { it.key })
        assertEquals(listOf(PhoneSetupStep.BATTERY), rail.filter { it.here }.map { it.key })
        assertEquals(listOf(1, 2, 3, 4, 5), rail.map { it.number })
    }

    @Test
    fun noWordNamesAPrivateAddressOrATailnetHost() {
        val privateV4 = Regex("""\b(?:10\.\d{1,3}|192\.168|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b""")
        val words = buildList {
            add(PhoneSetupRules.TITLE); add(PhoneSetupRules.BLURB); add(PhoneSetupRules.FINISHED_BLURB)
            for (step in PhoneSetupFlow.STEPS) {
                add(PhoneSetupRules.title(step)); add(PhoneSetupRules.blurb(step)); add(PhoneSetupRules.railLabel(step))
                add(PhoneSetupFlow.consequence(step))
            }
        }
        for (w in words) {
            assertNull(privateV4.find(w), w)
            assertFalse(w.contains(".ts.net"), w)
        }
    }
}
