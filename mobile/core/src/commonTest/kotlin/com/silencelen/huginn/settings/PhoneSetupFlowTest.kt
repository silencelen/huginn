package com.silencelen.huginn.settings

import com.silencelen.huginn.data.Account
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The phone's first run, asserted without a phone.
 *
 * Every case is one of the order's attacks: a permission prompt asked on an
 * Android that has none, a denial that loops back into the prompt, a skip that
 * blocks the finish line, a bad token that lets the reader walk on into steps
 * that cannot work, a kill mid-flow that starts them over, and an existing
 * install dragged through a first run it never needed.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class PhoneSetupFlowTest {

    private fun facts(
        sdk: Int = 34,
        configured: Boolean = false,
        notify: Boolean = false,
        battery: Boolean = false,
        mic: Boolean = false,
        claude: PhoneStepStatus? = null,
    ) = PhoneSetupFacts(
        sdkInt = sdk,
        serverConfigured = configured,
        notifyGranted = notify,
        batteryExempt = battery,
        micGranted = mic,
        claude = claude,
    )

    private fun fresh(sdk: Int = 34) = PhoneSetupFlow.start(null, facts(sdk = sdk))

    /** CONNECT proven, standing on CLAUDE. */
    private fun connected(sdk: Int = 34): PhoneSetupState =
        PhoneSetupFlow.next(PhoneSetupFlow.connected(fresh(sdk), "appd 3.21.1"))

    // ------------------------------------------------------- API 32 vs 33

    @Test
    fun notifyAppliesOnlyFromAndroid13() {
        assertFalse(PhoneSetupFlow.applies(PhoneSetupStep.NOTIFY, 32))
        assertTrue(PhoneSetupFlow.applies(PhoneSetupStep.NOTIFY, 33))
        assertTrue(PhoneSetupFlow.applies(PhoneSetupStep.NOTIFY, 35))
    }

    @Test
    fun onAndroid12NotifyIsDoneWithoutAsking() {
        val s = PhoneSetupFlow.withLive(connected(sdk = 32), facts(sdk = 32, configured = true))
        val st = s.statusOf(PhoneSetupStep.NOTIFY)
        assertIs<PhoneStepStatus.Done>(st)
        assertEquals(PhoneSetupFlow.NOTIFY_NOT_ASKED, st.detail)
        // And the flow walks straight past it: CLAUDE -> BATTERY, never NOTIFY.
        val after = PhoneSetupFlow.next(PhoneSetupFlow.claudeChecked(s, PhoneStepStatus.Done("claude 2")))
        assertEquals(PhoneSetupStep.BATTERY, after.current)
        assertFalse(PhoneSetupFlow.mayAsk(after, PhoneSetupStep.NOTIFY), "nothing to ask on 32")
    }

    @Test
    fun onAndroid13NotifyIsAskedAndNotPreSettled() {
        val s = PhoneSetupFlow.withLive(connected(sdk = 33), facts(sdk = 33, configured = true))
        assertEquals(PhoneStepStatus.Pending, s.statusOf(PhoneSetupStep.NOTIFY))
        val after = PhoneSetupFlow.next(PhoneSetupFlow.claudeChecked(s, PhoneStepStatus.Done("claude 2")))
        assertEquals(PhoneSetupStep.NOTIFY, after.current)
        assertTrue(PhoneSetupFlow.mayAsk(after, PhoneSetupStep.NOTIFY))
        assertTrue(PhoneSetupFlow.primaryAsks(after), "an unasked permission step's button is the ask")
    }

    // --------------------------------------------------- denied for good

    @Test
    fun aFirstDenialSettlesTheStepAndDoesNotLoop() {
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true))
        s = PhoneSetupFlow.next(PhoneSetupFlow.claudeChecked(s, PhoneStepStatus.Done("claude 2")))
        assertEquals(PhoneSetupStep.NOTIFY, s.current)
        s = PhoneSetupFlow.answer(s, PhoneSetupStep.NOTIFY, PermissionAnswer.DENIED)
        val st = s.statusOf(PhoneSetupStep.NOTIFY)
        assertIs<PhoneStepStatus.Denied>(st)
        assertFalse(st.forGood)
        // Settled: the reader may move on, and nothing re-prompts on its own.
        assertTrue(PhoneSetupFlow.canAdvance(s))
        assertFalse(PhoneSetupFlow.primaryAsks(s), "the way on from a denial is Next, never the prompt again")
        // The system will still show its dialog once more, so asking again is on offer — on a press.
        assertTrue(PhoneSetupFlow.mayAsk(s, PhoneSetupStep.NOTIFY))
        assertTrue(PhoneSetupFlow.offersSystemSettings(s, PhoneSetupStep.NOTIFY))
    }

    @Test
    fun deniedTwiceIsSettledOffersSystemSettingsAndTheFlowFinishes() {
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true))
        s = PhoneSetupFlow.next(PhoneSetupFlow.claudeChecked(s, PhoneStepStatus.Done("claude 2")))
        s = PhoneSetupFlow.answer(s, PhoneSetupStep.NOTIFY, PermissionAnswer.DENIED)
        s = PhoneSetupFlow.answer(s, PhoneSetupStep.NOTIFY, PermissionAnswer.DENIED_FOR_GOOD)
        val st = s.statusOf(PhoneSetupStep.NOTIFY)
        assertIs<PhoneStepStatus.Denied>(st)
        assertTrue(st.forGood)
        // No prompt to offer — the system would not show one — only its settings page.
        assertFalse(PhoneSetupFlow.mayAsk(s, PhoneSetupStep.NOTIFY))
        assertTrue(PhoneSetupFlow.offersSystemSettings(s, PhoneSetupStep.NOTIFY))
        assertEquals("You won't get alerts.", PhoneSetupFlow.consequence(PhoneSetupStep.NOTIFY))
        // And it does not hold the flow: deny battery and mic for good too, and it finishes.
        s = PhoneSetupFlow.next(s)
        assertEquals(PhoneSetupStep.BATTERY, s.current)
        s = PhoneSetupFlow.next(PhoneSetupFlow.answer(s, PhoneSetupStep.BATTERY, PermissionAnswer.DENIED_FOR_GOOD))
        assertEquals(PhoneSetupStep.MIC, s.current)
        s = PhoneSetupFlow.next(PhoneSetupFlow.answer(s, PhoneSetupStep.MIC, PermissionAnswer.DENIED_FOR_GOOD))
        assertTrue(s.finished)
        assertTrue(PhoneSetupFlow.allResolved(s))
        assertTrue(PhoneSetupFlow.summary(s).contains("3 not allowed"), PhoneSetupFlow.summary(s))
    }

    @Test
    fun aDenialThatTheSystemLaterAllowsReadsAsDone() {
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true))
        s = PhoneSetupFlow.answer(s, PhoneSetupStep.NOTIFY, PermissionAnswer.DENIED_FOR_GOOD)
        // The reader went to system settings and switched it on: the live read wins.
        s = PhoneSetupFlow.withLive(s, facts(configured = true, notify = true))
        assertIs<PhoneStepStatus.Done>(s.statusOf(PhoneSetupStep.NOTIFY))
    }

    @Test
    fun aGrantRevokedOutsideTheAppIsAskableAgain() {
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true, mic = true))
        assertIs<PhoneStepStatus.Done>(s.statusOf(PhoneSetupStep.MIC))
        s = PhoneSetupFlow.withLive(s, facts(configured = true, mic = false))
        assertEquals(PhoneStepStatus.Pending, s.statusOf(PhoneSetupStep.MIC))
    }

    // ------------------------------------------------------------- skipped mic

    @Test
    fun micSkippedTheFlowFinishes() {
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true, notify = true, battery = true))
        s = PhoneSetupFlow.next(PhoneSetupFlow.claudeChecked(s, PhoneStepStatus.Done("claude 2")))
        assertEquals(PhoneSetupStep.MIC, s.current, "granted steps are walked past")
        assertTrue(PhoneSetupFlow.skippable(PhoneSetupStep.MIC))
        s = PhoneSetupFlow.skip(s)
        assertTrue(s.finished)
        assertEquals(PhoneStepStatus.Skipped, s.statusOf(PhoneSetupStep.MIC))
    }

    @Test
    fun aRerunShowsTheSkippedMicAsSkippedAndCanGrantIt() {
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true, notify = true, battery = true))
        s = PhoneSetupFlow.next(PhoneSetupFlow.claudeChecked(s, PhoneStepStatus.Done("claude 2")))
        s = PhoneSetupFlow.skip(s)
        val stored = PhoneSetupFlow.decode(PhoneSetupFlow.encode(s))
        assertNotNull(stored)
        val live = facts(configured = true, notify = true, battery = true)
        var rerun = PhoneSetupFlow.rerun(stored, live)
        assertFalse(rerun.finished)
        assertEquals(PhoneSetupStep.CONNECT, rerun.current, "a re-run starts at the top")
        assertIs<PhoneStepStatus.Done>(rerun.statusOf(PhoneSetupStep.CONNECT), "a configured server is not re-asked")
        assertEquals(PhoneStepStatus.Skipped, rerun.statusOf(PhoneSetupStep.MIC))
        rerun = PhoneSetupFlow.open(rerun, PhoneSetupStep.MIC)
        assertEquals(PhoneSetupStep.MIC, rerun.current)
        assertTrue(PhoneSetupFlow.mayAsk(rerun, PhoneSetupStep.MIC), "a skipped step can still be granted")
        rerun = PhoneSetupFlow.answer(rerun, PhoneSetupStep.MIC, PermissionAnswer.GRANTED)
        assertIs<PhoneStepStatus.Done>(rerun.statusOf(PhoneSetupStep.MIC))
    }

    // -------------------------------------------------------- connect fails

    @Test
    fun aFailedConnectStaysOnConnectWithTheError() {
        val s = PhoneSetupFlow.connectFailed(fresh(), "Rejected by huginn: check the token")
        assertEquals(PhoneSetupStep.CONNECT, s.current)
        assertEquals(PhoneStepStatus.Problem("Rejected by huginn: check the token"), s.statusOf(PhoneSetupStep.CONNECT))
        assertFalse(PhoneSetupFlow.canAdvance(s))
        assertFalse(PhoneSetupFlow.skippable(PhoneSetupStep.CONNECT))
        // Every way forward refuses.
        assertEquals(PhoneSetupStep.CONNECT, PhoneSetupFlow.next(s).current)
        assertFalse(PhoneSetupFlow.next(s).finished)
        assertEquals(PhoneSetupStep.CONNECT, PhoneSetupFlow.skip(s).current)
        for (later in PhoneSetupStep.entries - PhoneSetupStep.CONNECT) {
            assertFalse(PhoneSetupFlow.reachable(s, later), "$later reachable over a failed connect")
            assertEquals(PhoneSetupStep.CONNECT, PhoneSetupFlow.open(s, later).current)
            assertFalse(PhoneSetupFlow.mayAsk(PhoneSetupFlow.open(s, later), later))
        }
    }

    @Test
    fun anUnreachableServerIsTheSameRefusal() {
        val s = PhoneSetupFlow.connectFailed(fresh(), "huginn did not answer")
        assertFalse(PhoneSetupFlow.canAdvance(s))
        // A retry that then works opens the rest.
        val ok = PhoneSetupFlow.connected(s, "appd 3.21.1")
        assertTrue(PhoneSetupFlow.canAdvance(ok))
        assertEquals(PhoneSetupStep.CLAUDE, PhoneSetupFlow.next(ok).current)
    }

    @Test
    fun aFailedConnectSurvivesAKillAsAFailure() {
        // The token was saved before it was proven wrong; the store must not read
        // "configured" as "connected" and walk the reader past a bad token.
        val s = PhoneSetupFlow.connectFailed(fresh(), "Rejected by huginn")
        val back = PhoneSetupFlow.start(PhoneSetupFlow.decode(PhoneSetupFlow.encode(s)), facts(configured = true))
        assertEquals(PhoneSetupStep.CONNECT, back.current)
        assertIs<PhoneStepStatus.Problem>(back.statusOf(PhoneSetupStep.CONNECT))
    }

    @Test
    fun noServerYetMeansNoLaterStep() {
        val s = fresh()
        assertEquals(PhoneSetupStep.CONNECT, s.current)
        assertFalse(PhoneSetupFlow.canAdvance(s))
        assertFalse(PhoneSetupFlow.reachable(s, PhoneSetupStep.MIC))
    }

    // ------------------------------------------------------- killed mid-flow

    @Test
    fun aKillMidFlowResumesAtTheFirstUnsettledStep() {
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true))
        s = PhoneSetupFlow.next(PhoneSetupFlow.claudeChecked(s, PhoneStepStatus.Done("claude 2")))
        s = PhoneSetupFlow.next(PhoneSetupFlow.answer(s, PhoneSetupStep.NOTIFY, PermissionAnswer.GRANTED))
        assertEquals(PhoneSetupStep.BATTERY, s.current)
        val raw = PhoneSetupFlow.encode(s)
        // Process death. On the way back NOTIFY is still granted.
        val stored = PhoneSetupFlow.decode(raw)
        assertTrue(PhoneSetupFlow.shouldShow(stored, serverConfigured = true))
        val back = PhoneSetupFlow.start(stored, facts(configured = true, notify = true))
        assertEquals(PhoneSetupStep.BATTERY, back.current)
        assertIs<PhoneStepStatus.Done>(back.statusOf(PhoneSetupStep.CONNECT))
    }

    @Test
    fun aResumeNeverReasksAConfiguredServer() {
        // Stored progress from BEFORE the connect, but the server got configured
        // (Settings, or the kill landed between saving and recording).
        val stored = PhoneSetupFlow.decode(PhoneSetupFlow.encode(fresh()))
        val back = PhoneSetupFlow.start(stored, facts(configured = true))
        assertIs<PhoneStepStatus.Done>(back.statusOf(PhoneSetupStep.CONNECT))
        assertEquals(PhoneSetupStep.CLAUDE, back.current)
    }

    @Test
    fun aResumeStandsOnTheFirstUnsettledStepEvenIfAnEarlierOneWasLeftOpen() {
        // Current was MIC (reader jumped ahead from the rail), CLAUDE never answered.
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true, notify = true, battery = true))
        s = PhoneSetupFlow.open(s, PhoneSetupStep.MIC)
        val back = PhoneSetupFlow.start(PhoneSetupFlow.decode(PhoneSetupFlow.encode(s)),
            facts(configured = true, notify = true, battery = true))
        assertEquals(PhoneSetupStep.CLAUDE, back.current)
    }

    @Test
    fun garbageProgressReadsAsNoProgress() {
        assertNull(PhoneSetupFlow.decode(null))
        assertNull(PhoneSetupFlow.decode(""))
        assertNull(PhoneSetupFlow.decode("{not json"))
        assertNull(PhoneSetupFlow.decode("[]"))
    }

    @Test
    fun progressRoundTripsEveryState() {
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true))
        s = PhoneSetupFlow.claudeChecked(s, PhoneStepStatus.Problem("not signed in"))
        s = PhoneSetupFlow.answer(s, PhoneSetupStep.NOTIFY, PermissionAnswer.DENIED_FOR_GOOD)
        s = PhoneSetupFlow.answer(s, PhoneSetupStep.BATTERY, PermissionAnswer.DENIED)
        s = PhoneSetupFlow.open(s, PhoneSetupStep.MIC)
        s = PhoneSetupFlow.skip(s)
        val back = assertNotNull(PhoneSetupFlow.decode(PhoneSetupFlow.encode(s)))
        assertEquals(s.results, back.results)
        assertEquals(s.finished, back.finished)
        assertEquals(s.current, back.current)
    }

    // ------------------------------------------------------- existing install

    @Test
    fun anExistingInstallWithAServerSeesNoFirstRun() {
        assertFalse(PhoneSetupFlow.shouldShow(stored = null, serverConfigured = true))
    }

    @Test
    fun aFreshInstallSeesTheFirstRun() {
        assertTrue(PhoneSetupFlow.shouldShow(stored = null, serverConfigured = false))
    }

    @Test
    fun aFinishedFlowIsNotShownAgain() {
        val done = PhoneSetupState(finished = true)
        assertFalse(PhoneSetupFlow.shouldShow(done, serverConfigured = true))
        assertFalse(PhoneSetupFlow.shouldShow(done, serverConfigured = false))
    }

    @Test
    fun closingAfterConnectingEndsTheFirstRunButClosingBeforeDoesNot() {
        val mid = PhoneSetupFlow.close(PhoneSetupFlow.withLive(connected(), facts(configured = true)))
        assertFalse(PhoneSetupFlow.shouldShow(PhoneSetupFlow.decode(PhoneSetupFlow.encode(mid)), serverConfigured = true))
        // Closed with no server: the app can do nothing, so the next launch offers it again.
        val early = PhoneSetupFlow.close(fresh())
        assertTrue(PhoneSetupFlow.shouldShow(PhoneSetupFlow.decode(PhoneSetupFlow.encode(early)), serverConfigured = false))
    }

    @Test
    fun theAppsOwnNotificationPromptStaysQuietWhileSetupIsOrWasTheAnswer() {
        // Existing install, no setup ever: the old behaviour (ask once) stands.
        assertTrue(PhoneSetupFlow.mayAutoAskNotifications(stored = null, showing = false))
        // The flow is on screen: it asks, nobody else does.
        assertFalse(PhoneSetupFlow.mayAutoAskNotifications(stored = null, showing = true))
        // A denial or a skip in setup is an answer, not an invitation to ask on every launch.
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true))
        val denied = PhoneSetupFlow.answer(s, PhoneSetupStep.NOTIFY, PermissionAnswer.DENIED)
        assertFalse(PhoneSetupFlow.mayAutoAskNotifications(denied, showing = false))
        s = PhoneSetupFlow.open(s, PhoneSetupStep.NOTIFY)
        assertFalse(PhoneSetupFlow.mayAutoAskNotifications(PhoneSetupFlow.skip(s), showing = false))
    }

    // ------------------------------------------------------------- claude

    @Test
    fun claudeSignedInIsDoneAndSaysWho() {
        val v = PhoneSetupFlow.claudeVerdict("2.1.0 (Claude Code)", Account(loggedIn = true, email = "user@example.com"))
        assertIs<PhoneStepStatus.Done>(v)
        assertTrue(v.detail.contains("2.1.0") && v.detail.contains("user@example.com"), v.detail)
    }

    @Test
    fun claudeMissingOrSignedOutSaysWhatToDoOnTheServerAndNeverBlocks() {
        for (version in listOf(null, "", "unknown", "none")) {
            val v = PhoneSetupFlow.claudeVerdict(version, Account(loggedIn = true, email = "user@example.com"))
            assertIs<PhoneStepStatus.Problem>(v, "version=$version")
            assertTrue(v.reason.contains("server"), v.reason)
        }
        val out = PhoneSetupFlow.claudeVerdict("2.1.0", Account(loggedIn = false, error = "not signed in"))
        assertIs<PhoneStepStatus.Problem>(out)
        assertTrue(out.reason.contains("sign in", ignoreCase = true), out.reason)
        // Informational: a problem is still an answer the flow moves past.
        val s = PhoneSetupFlow.claudeChecked(connected(), out)
        assertTrue(PhoneSetupFlow.canAdvance(s))
        assertEquals(PhoneSetupStep.NOTIFY, PhoneSetupFlow.next(s).current)
    }

    @Test
    fun theDaemonsLiveClaudeAnswerReplacesAStaleOne() {
        val s = PhoneSetupFlow.claudeChecked(connected(), PhoneStepStatus.Problem("not signed in"))
        val live = PhoneSetupFlow.withLive(s, facts(configured = true, claude = PhoneStepStatus.Done("2.1.0, signed in")))
        assertIs<PhoneStepStatus.Done>(live.statusOf(PhoneSetupStep.CLAUDE))
        // And an unknown live answer leaves what was recorded alone.
        assertIs<PhoneStepStatus.Problem>(PhoneSetupFlow.withLive(s, facts(configured = true)).statusOf(PhoneSetupStep.CLAUDE))
    }

    // ------------------------------------------------------------ the rules

    @Test
    fun onlyConnectIsUnskippable() {
        assertFalse(PhoneSetupFlow.skippable(PhoneSetupStep.CONNECT))
        for (step in PhoneSetupStep.entries - PhoneSetupStep.CONNECT) assertTrue(PhoneSetupFlow.skippable(step), "$step")
    }

    @Test
    fun theStepsAreInTheOrdersOrder() {
        assertEquals(
            listOf(PhoneSetupStep.CONNECT, PhoneSetupStep.CLAUDE, PhoneSetupStep.NOTIFY, PhoneSetupStep.BATTERY, PhoneSetupStep.MIC),
            PhoneSetupFlow.STEPS,
        )
    }

    @Test
    fun theDesktopStepsAreUntouched() {
        // A phone step set BESIDE the desktop one, not folded into it.
        assertEquals(
            listOf("ROUTE", "TOKEN", "CLAUDE", "DEVICE", "LOCAL_AI", "NOTIFY", "AUTOSTART"),
            SetupFlow.STEPS.map { it.name },
        )
    }

    @Test
    fun theSummaryCountsRatherThanClaims() {
        var s = PhoneSetupFlow.withLive(connected(), facts(configured = true))
        s = PhoneSetupFlow.claudeChecked(s, PhoneStepStatus.Problem("not signed in"))
        s = PhoneSetupFlow.answer(s, PhoneSetupStep.NOTIFY, PermissionAnswer.GRANTED)
        s = PhoneSetupFlow.answer(s, PhoneSetupStep.BATTERY, PermissionAnswer.DENIED)
        s = PhoneSetupFlow.open(s, PhoneSetupStep.MIC)
        s = PhoneSetupFlow.skip(s)
        assertEquals("2 of 5 set up · 1 needs the server · 1 not allowed · 1 skipped", PhoneSetupFlow.summary(s))
    }
}
